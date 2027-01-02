#include <android/log.h>
#include <jni.h>
#include <algorithm>
#include <cmath>
#include <iomanip>
#include <sstream>
#include <string>
#include <unistd.h>
#include <sampling.h>

#include "logging.h"
#include "chat.h"
#include "common.h"
#include "llama.h"

template<class T>
static std::string join(const std::vector<T> &values, const std::string &delim) {
    std::ostringstream str;
    for (size_t i = 0; i < values.size(); i++) {
        str << values[i];
        if (i < values.size() - 1) { str << delim; }
    }
    return str.str();
}

/**
 * LLama resources: context, model, batch and sampler
 */
constexpr int   N_THREADS_MIN           = 2;
constexpr int   N_THREADS_MAX           = 8;
constexpr int   N_THREADS_HEADROOM      = 1;

constexpr int   MIN_CONTEXT_SIZE        = 256;
constexpr int   DEFAULT_CONTEXT_SIZE    = 2048;
constexpr int   MAX_CONTEXT_SIZE        = 8192;
constexpr int   OVERFLOW_HEADROOM       = 4;
constexpr int   DEFAULT_BATCH_SIZE      = 256;
constexpr float DEFAULT_SAMPLER_TEMP    = 0.35f;

static int                              g_context_size      = DEFAULT_CONTEXT_SIZE;
static int                              g_threads           = 4;
static int                              g_batch_size        = DEFAULT_BATCH_SIZE;
static bool                             g_use_mmap          = true;
static float                            g_temp              = DEFAULT_SAMPLER_TEMP;
static float                            g_top_p             = 0.90f;
static int                              g_top_k             = 40;
static float                            g_repeat_penalty    = 1.12f;
static std::string                      g_last_error;

static llama_model                      * g_model           = nullptr;
static llama_context                    * g_context         = nullptr;
static common_batch                       g_batch;
static common_chat_templates_ptr          g_chat_templates;
static common_sampler                   * g_sampler         = nullptr;

static void reset_long_term_states(const bool clear_kv_cache = true);
static void reset_short_term_states();
static void unload_native_resources();

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_init(JNIEnv *env, jobject /*unused*/, jstring nativeLibDir) {
    llama_log_set(aichat_android_log_callback, nullptr);

#ifdef GGML_BACKEND_DL
    if (nativeLibDir != nullptr) {
        const auto *path_to_backend = env->GetStringUTFChars(nativeLibDir, 0);
        if (path_to_backend != nullptr) {
            ggml_backend_load_all_from_path(path_to_backend);
            env->ReleaseStringUTFChars(nativeLibDir, path_to_backend);
        }
    }
#else
    (void) nativeLibDir;
#endif

    llama_backend_init();
    g_last_error.clear();
    LOGi("Backend initiated (reg_count=%zu); Log handler set.", ggml_backend_reg_count());
}

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_nativeConfigure(
        JNIEnv *, jobject,
        jint threads, jint batchSize, jboolean useMmap,
        jfloat temperature, jfloat topP, jint topK, jfloat repeatPenalty) {
    g_threads = std::max(1, std::min(16, static_cast<int>(threads)));
    g_batch_size = std::max(32, std::min(1024, static_cast<int>(batchSize)));
    g_use_mmap = (useMmap != JNI_FALSE);
    g_temp = std::max(0.0f, std::min(2.0f, static_cast<float>(temperature)));
    g_top_p = std::max(0.05f, std::min(1.0f, static_cast<float>(topP)));
    g_top_k = std::max(1, std::min(200, static_cast<int>(topK)));
    g_repeat_penalty = std::max(1.0f, std::min(2.0f, static_cast<float>(repeatPenalty)));
    LOGi("Configured llama.cpp: threads=%d batch=%d mmap=%d temp=%.2f topP=%.2f topK=%d rep=%.2f",
         g_threads, g_batch_size, g_use_mmap ? 1 : 0, g_temp, g_top_p, g_top_k, g_repeat_penalty);
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_nativeLastError(JNIEnv *env, jobject) {
    return env->NewStringUTF(g_last_error.c_str());
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_load(JNIEnv *env, jobject, jstring jmodel_path) {
    if (g_model != nullptr || g_context != nullptr) {
        unload_native_resources();
    }
    g_last_error.clear();

    llama_model_params model_params = llama_model_default_params();
    model_params.load_mode = g_use_mmap ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;

    const auto *model_path = env->GetStringUTFChars(jmodel_path, 0);
    auto *model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(jmodel_path, model_path);
    if (!model) {
        g_last_error = "Echec llama_model_load_from_file (architecture GGUF non supportee, fichier corrompu ou RAM insuffisante)";
        LOGe("%s: %s", __func__, g_last_error.c_str());
        return 1;
    }
    g_model = model;
    return 0;
}

static llama_context *init_context(llama_model *model, const int n_ctx = DEFAULT_CONTEXT_SIZE) {
    if (!model) {
        g_last_error = "Modèle null dans init_context";
        LOGe("%s: model cannot be null", __func__);
        return nullptr;
    }

    const int online_cpus = std::max(2, (int) sysconf(_SC_NPROCESSORS_ONLN));
    const int n_threads = g_threads > 0
            ? std::min(g_threads, std::max(N_THREADS_MIN, online_cpus))
            : std::max(N_THREADS_MIN, std::min(N_THREADS_MAX, online_cpus - N_THREADS_HEADROOM));
    LOGi("%s: Using %d threads", __func__, n_threads);

    const int trained_context_size = llama_model_n_ctx_train(model);
    int initial_ctx = trained_context_size > 0 ? std::min(n_ctx, trained_context_size) : n_ctx;
    initial_ctx = std::max(MIN_CONTEXT_SIZE, std::min(MAX_CONTEXT_SIZE, initial_ctx));

    // Try requested context first, then gracefully step down if KV-cache allocation OOMs
    std::vector<int> candidates = { initial_ctx };
    if (initial_ctx > 1024) candidates.push_back(1024);
    if (initial_ctx > 512) candidates.push_back(512);
    if (initial_ctx > 256) candidates.push_back(256);

    for (const int candidate_ctx : candidates) {
        llama_context_params ctx_params = llama_context_default_params();
        const int eff_batch = std::max(32, std::min(g_batch_size, candidate_ctx));
        ctx_params.n_ctx = static_cast<uint32_t>(candidate_ctx);
        ctx_params.n_batch = static_cast<uint32_t>(eff_batch);
        ctx_params.n_ubatch = static_cast<uint32_t>(std::min(eff_batch, 512));
        ctx_params.n_threads = n_threads;
        ctx_params.n_threads_batch = n_threads;

        auto *context = llama_init_from_model(model, ctx_params);
        if (context != nullptr) {
            LOGi("%s: Context initialized with n_ctx=%d n_batch=%d", __func__, candidate_ctx, eff_batch);
            return context;
        }
        LOGe("%s: llama_init_from_model failed for n_ctx=%d, retrying smaller context...", __func__, candidate_ctx);
    }

    g_last_error = "Impossible d'allouer le contexte KV en RAM meme a 256 tokens";
    return nullptr;
}

static common_sampler *new_sampler(float temp, float top_p, int top_k, float repeat_penalty) {
    common_params_sampling sparams;
    sparams.temp = temp;
    sparams.top_p = top_p;
    sparams.top_k = top_k;
    sparams.penalty_repeat = repeat_penalty;
    return common_sampler_init(g_model, sparams);
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_prepare(
        JNIEnv * /*env*/, jobject /*unused*/, jint requested_context_size) {
    if (requested_context_size < MIN_CONTEXT_SIZE || requested_context_size > MAX_CONTEXT_SIZE) {
        g_last_error = "Taille de contexte demandee hors bornes (256..8192)";
        return 1;
    }
    auto *context = init_context(g_model, requested_context_size);
    if (!context) { return 1; }
    g_context = context;
    g_context_size = static_cast<int>(llama_n_ctx(g_context));
    g_batch = common_batch(context);
    try {
        g_chat_templates = common_chat_templates_init(g_model, "");
    } catch (const std::exception &e) {
        LOGe("%s: common_chat_templates_init threw: %s (falling back to plain prompt)", __func__, e.what());
        g_chat_templates.reset();
    } catch (...) {
        LOGe("%s: common_chat_templates_init threw unknown error (falling back to plain prompt)", __func__);
        g_chat_templates.reset();
    }
    g_sampler = new_sampler(g_temp, g_top_p, g_top_k, g_repeat_penalty);
    if (!g_sampler) {
        g_last_error = "Echec initialisation du sampler llama.cpp";
        g_chat_templates.reset();
        g_batch = common_batch();
        llama_free(g_context);
        g_context = nullptr;
        return 1;
    }
    g_last_error.clear();
    return 0;
}

static std::string get_backend() {
    std::vector<std::string> backends;
    for (size_t i = 0; i < ggml_backend_reg_count(); i++) {
        auto *reg = ggml_backend_reg_get(i);
        std::string name = ggml_backend_reg_name(reg);
        if (name != "CPU") {
            backends.push_back(ggml_backend_reg_name(reg));
        }
    }
    return backends.empty() ? "CPU" : join(backends, ",");
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_systemInfo(JNIEnv *env, jobject /*unused*/) {
    return env->NewStringUTF(llama_print_system_info());
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_benchModel(JNIEnv *env, jobject /*unused*/, jint pp, jint tg,
                                                      jint pl, jint nr) {
    auto *context = init_context(g_model, std::max(MIN_CONTEXT_SIZE, pp));
    if (!context) {
        const auto *const err_msg = "Fail to init_context! Bench aborted.";
        LOGe(err_msg);
        return env->NewStringUTF(err_msg);
    }

    auto pp_avg = 0.0;
    auto tg_avg = 0.0;
    auto pp_std = 0.0;
    auto tg_std = 0.0;

    const uint32_t n_ctx = llama_n_ctx(context);
    LOGi("n_ctx = %d", n_ctx);

    int i, j;
    int nri;
    for (nri = 0; nri < nr; nri++) {
        LOGi("Benchmark prompt processing (pp = %d)", pp);

        common_batch batch(context);

        const int n_tokens = pp;
        for (i = 0; i < n_tokens; i++) {
            batch.add(0, i, 0, false);
        }

        batch.set_output(batch.size() - 1, true);
        llama_memory_clear(llama_get_memory(context), false);

        const auto t_pp_start = ggml_time_us();
        if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            LOGe("llama_decode() failed during prompt processing");
        }
        const auto t_pp_end = ggml_time_us();

        LOGi("Benchmark text generation (tg = %d)", tg);

        llama_memory_clear(llama_get_memory(context), false);
        const auto t_tg_start = ggml_time_us();
        for (i = 0; i < tg; i++) {
            batch.clear();
            for (j = 0; j < pl; j++) {
                batch.add(0, i, j, true);
            }

            if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                LOGe("llama_decode() failed during text generation");
            }
        }
        const auto t_tg_end = ggml_time_us();

        llama_memory_clear(llama_get_memory(context), false);

        const auto t_pp = double(t_pp_end - t_pp_start) / 1000000.0;
        const auto t_tg = double(t_tg_end - t_tg_start) / 1000000.0;

        const auto speed_pp = double(pp) / t_pp;
        const auto speed_tg = double(pl * tg) / t_tg;

        pp_avg += speed_pp;
        tg_avg += speed_tg;

        pp_std += speed_pp * speed_pp;
        tg_std += speed_tg * speed_tg;

        LOGi("pp %f t/s, tg %f t/s", speed_pp, speed_tg);
    }

    llama_free(context);

    pp_avg /= double(nr);
    tg_avg /= double(nr);

    if (nr > 1) {
        pp_std = sqrt(pp_std / double(nr - 1) - pp_avg * pp_avg * double(nr) / double(nr - 1));
        tg_std = sqrt(tg_std / double(nr - 1) - tg_avg * tg_avg * double(nr) / double(nr - 1));
    } else {
        pp_std = 0;
        tg_std = 0;
    }

    char model_desc[128];
    llama_model_desc(g_model, model_desc, sizeof(model_desc));

    const auto model_size = double(llama_model_size(g_model)) / 1024.0 / 1024.0 / 1024.0;
    const auto model_n_params = double(llama_model_n_params(g_model)) / 1e9;

    const auto backend = get_backend();
    std::stringstream result;
    result << std::setprecision(3);
    result << "| model | size | params | backend | test | t/s |\n";
    result << "| --- | --- | --- | --- | --- | --- |\n";
    result << "| " << model_desc << " | " << model_size << "GiB | " << model_n_params << "B | "
           << backend << " | pp " << pp << " | " << pp_avg << " ± " << pp_std << " |\n";
    result << "| " << model_desc << " | " << model_size << "GiB | " << model_n_params << "B | "
           << backend << " | tg " << tg << " | " << tg_avg << " ± " << tg_std << " |\n";
    return env->NewStringUTF(result.str().c_str());
}


/**
 * Completion loop's long-term states:
 * - chat management
 * - position tracking
 */
constexpr const char *ROLE_SYSTEM       = "system";
constexpr const char *ROLE_USER         = "user";
constexpr const char *ROLE_ASSISTANT    = "assistant";

static std::vector<common_chat_msg> chat_msgs;
static llama_pos current_position = 0;
static std::string g_pending_system_prompt;
static bool g_system_decoded = false;

static void reset_long_term_states(const bool clear_kv_cache) {
    chat_msgs.clear();
    current_position = 0;
    g_pending_system_prompt.clear();
    g_system_decoded = false;

    if (clear_kv_cache && g_context != nullptr)
        llama_memory_clear(llama_get_memory(g_context), false);
}

static std::string apply_template_safe(
        const std::vector<common_chat_msg> &messages,
        const bool add_ass,
        bool &ok) {
    ok = false;
    if (!g_chat_templates) {
        return "";
    }
    for (const bool try_jinja : { true, false }) {
        try {
            common_chat_templates_inputs inputs;
            inputs.messages = messages;
            inputs.add_generation_prompt = add_ass;
            inputs.use_jinja = try_jinja;
            auto result = common_chat_templates_apply(g_chat_templates.get(), inputs);
            ok = true;
            return result.prompt.str();
        } catch (const std::exception &e) {
            LOGe("%s: chat template failed (use_jinja=%d): %s", __func__, try_jinja ? 1 : 0, e.what());
        } catch (...) {
            LOGe("%s: chat template threw unknown exception (use_jinja=%d)", __func__, try_jinja ? 1 : 0);
        }
    }
    return "";
}

static std::string chat_add_and_format(const std::string &role, const std::string &content) {
    common_chat_msg new_msg;
    new_msg.role = role;
    new_msg.content = content;

    bool past_ok = true;
    std::string fmt_past;
    if (!chat_msgs.empty()) {
        fmt_past = apply_template_safe(chat_msgs, false, past_ok);
    }

    std::vector<common_chat_msg> next_msgs = chat_msgs;
    next_msgs.push_back(new_msg);
    bool next_ok = false;
    std::string fmt_next = apply_template_safe(next_msgs, role == ROLE_USER, next_ok);

    if (next_ok && past_ok && fmt_next.size() >= fmt_past.size()) {
        chat_msgs = std::move(next_msgs);
        std::string diff;
        if (role == ROLE_USER && !fmt_past.empty() && fmt_past.back() == '\n') {
            diff.push_back('\n');
        }
        diff.append(fmt_next.substr(fmt_past.size()));
        return diff;
    }

    // Fallback when template rejects standalone system role (e.g. Gemma/Mistral) or fails Jinja
    if (role == ROLE_USER && !g_system_decoded && !g_pending_system_prompt.empty()) {
        common_chat_msg merged_user;
        merged_user.role = ROLE_USER;
        merged_user.content = g_pending_system_prompt + "\n\n" + content;
        std::vector<common_chat_msg> fallback_msgs = { merged_user };
        bool fb_ok = false;
        std::string fb_fmt = apply_template_safe(fallback_msgs, true, fb_ok);
        if (fb_ok && !fb_fmt.empty()) {
            chat_msgs = std::move(fallback_msgs);
            g_pending_system_prompt.clear();
            g_system_decoded = true;
            return fb_fmt;
        }
    }

    chat_msgs.push_back(new_msg);
    if (role == ROLE_SYSTEM) {
        return "";
    }
    if (role == ROLE_USER) {
        std::string plain;
        if (!g_system_decoded && !g_pending_system_prompt.empty()) {
            plain += g_pending_system_prompt + "\n\n";
            g_pending_system_prompt.clear();
            g_system_decoded = true;
        }
        plain += "User: " + content + "\nAssistant:";
        return plain;
    }
    return content;
}

/**
 * Completion loop's short-term states
 */
static llama_pos stop_generation_position = 0;
static jint generated_token_count = 0;
static std::string cached_token_chars;
static std::ostringstream assistant_ss;

static void throw_generation_error(JNIEnv *env, const char *message) {
    jclass exception_class = env->FindClass("java/lang/IllegalStateException");
    if (exception_class != nullptr) {
        env->ThrowNew(exception_class, message);
    }
}

static void reset_short_term_states() {
    stop_generation_position = 0;
    cached_token_chars.clear();
    assistant_ss.str("");
    assistant_ss.clear();
}

static int decode_tokens_in_batches(
        llama_context *context,
        common_batch &batch,
        const llama_tokens &tokens,
        const llama_pos start_pos,
        const bool compute_last_logit = false) {
    const int batch_limit = std::max(32, std::min(g_batch_size, (int) llama_n_ctx(context)));
    LOGd("%s: Decode %d tokens starting at position %d (batch=%d)", __func__, (int) tokens.size(), start_pos, batch_limit);
    for (int i = 0; i < (int) tokens.size(); i += batch_limit) {
        const int cur_batch_size = std::min((int) tokens.size() - i, batch_limit);
        batch.clear();

        for (int j = 0; j < cur_batch_size; j++) {
            const llama_token token_id = tokens[i + j];
            const llama_pos position = start_pos + i + j;
            const bool want_logit = compute_last_logit && (i + j == (int) tokens.size() - 1);
            batch.add(token_id, position, 0, want_logit);
        }

        const int decode_result = llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch.get());
        if (decode_result) {
            LOGe("%s: llama_decode failed w/ %d", __func__, decode_result);
            return 1;
        }
    }
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_processSystemPrompt(
        JNIEnv *env,
        jobject /*unused*/,
        jstring jsystem_prompt
) {
    reset_long_term_states(true);
    reset_short_term_states();
    g_last_error.clear();

    const auto *system_prompt_c = env->GetStringUTFChars(jsystem_prompt, nullptr);
    std::string sys_text(system_prompt_c ? system_prompt_c : "");
    if (system_prompt_c != nullptr) {
        env->ReleaseStringUTFChars(jsystem_prompt, system_prompt_c);
    }

    g_pending_system_prompt = sys_text;
    const bool has_chat_template = g_chat_templates && common_chat_templates_was_explicit(g_chat_templates.get());
    std::string formatted_system_prompt;
    if (has_chat_template) {
        formatted_system_prompt = chat_add_and_format(ROLE_SYSTEM, sys_text);
    } else {
        formatted_system_prompt = sys_text + "\n\n";
    }

    if (formatted_system_prompt.empty()) {
        // Template defers system prompt rendering until first user message (e.g., Gemma)
        g_system_decoded = false;
        current_position = 0;
        return 0;
    }

    auto system_tokens = common_tokenize(g_context, formatted_system_prompt,
                                         has_chat_template, has_chat_template);
    const int max_sys_tokens = std::max(32, g_context_size / 2);
    if ((int) system_tokens.size() > max_sys_tokens) {
        system_tokens.resize(static_cast<size_t>(max_sys_tokens));
    }

    if (system_tokens.empty()) {
        g_system_decoded = false;
        return 0;
    }

    if (decode_tokens_in_batches(g_context, g_batch, system_tokens, current_position)) {
        g_last_error = "Echec llama_decode pendant le system prompt";
        return 2;
    }

    current_position = static_cast<llama_pos>(system_tokens.size());
    g_system_decoded = true;
    g_pending_system_prompt.clear();
    return 0;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_processUserPrompt(
        JNIEnv *env,
        jobject /*unused*/,
        jstring juser_prompt,
        jint n_predict
) {
    reset_short_term_states();
    generated_token_count = 0;
    g_last_error.clear();

    const auto *const user_prompt_c = env->GetStringUTFChars(juser_prompt, nullptr);
    std::string user_text(user_prompt_c ? user_prompt_c : "");
    if (user_prompt_c != nullptr) {
        env->ReleaseStringUTFChars(juser_prompt, user_prompt_c);
    }

    const bool has_chat_template = g_chat_templates && common_chat_templates_was_explicit(g_chat_templates.get());
    std::string formatted_user_prompt;
    if (has_chat_template) {
        formatted_user_prompt = chat_add_and_format(ROLE_USER, user_text);
    } else {
        if (!g_system_decoded && !g_pending_system_prompt.empty()) {
            formatted_user_prompt = g_pending_system_prompt + "\n\n" + user_text + "\n";
            g_pending_system_prompt.clear();
            g_system_decoded = true;
        } else {
            formatted_user_prompt = user_text + "\n";
        }
    }

    auto user_tokens = common_tokenize(g_context, formatted_user_prompt, has_chat_template, has_chat_template);
    const int max_context_position = g_context_size - OVERFLOW_HEADROOM;
    const int min_gen_budget = std::min(64, std::max(16, max_context_position / 4));

    // If multi-turn KV cache is nearly full, restart context window cleanly with last turn
    if (current_position + min_gen_budget + 16 >= max_context_position) {
        LOGi("%s: Context window nearly full (%d/%d); resetting KV cache for fresh turn",
             __func__, (int) current_position, max_context_position);
        llama_memory_clear(llama_get_memory(g_context), false);
        current_position = 0;
    }

    const int max_prompt_tokens = std::max(16, max_context_position - current_position - min_gen_budget);
    if ((int) user_tokens.size() > max_prompt_tokens) {
        LOGi("%s: Trimming oversized user prompt (%d -> %d tokens) to fit n_ctx=%d",
             __func__, (int) user_tokens.size(), max_prompt_tokens, g_context_size);
        // Keep trailing tokens where instruction/question resides
        const size_t drop = user_tokens.size() - static_cast<size_t>(max_prompt_tokens);
        user_tokens.erase(user_tokens.begin(), user_tokens.begin() + static_cast<std::ptrdiff_t>(drop));
    }

    const int user_prompt_size = static_cast<int>(user_tokens.size());
    const int available_generation_tokens = max_context_position - current_position - user_prompt_size;
    if (available_generation_tokens <= 0) {
        g_last_error = "Contexte insuffisant pour generer une reponse";
        LOGe("%s: No context remains for generation", __func__);
        return 1;
    }

    if (decode_tokens_in_batches(g_context, g_batch, user_tokens, current_position, true)) {
        g_last_error = "Echec llama_decode pendant le prompt utilisateur";
        LOGe("%s: llama_decode() failed!", __func__);
        return 2;
    }

    current_position += user_prompt_size;
    stop_generation_position = current_position +
            std::max(1, std::min(static_cast<int>(n_predict), available_generation_tokens));
    return 0;
}

static bool is_valid_utf8(const char *string) {
    if (!string) { return true; }

    const auto *bytes = (const unsigned char *) string;
    int num;

    while (*bytes != 0x00) {
        if ((*bytes & 0x80) == 0x00) {
            num = 1;
        } else if ((*bytes & 0xE0) == 0xC0) {
            num = 2;
        } else if ((*bytes & 0xF0) == 0xE0) {
            num = 3;
        } else if ((*bytes & 0xF8) == 0xF0) {
            num = 4;
        } else {
            return false;
        }

        bytes += 1;
        for (int i = 1; i < num; ++i) {
            if ((*bytes & 0xC0) != 0x80) {
                return false;
            }
            bytes += 1;
        }
    }
    return true;
}

extern "C"
JNIEXPORT jstring JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_generateNextToken(
        JNIEnv *env,
        jobject /*unused*/
) {
    if (!g_model || !g_context || !g_sampler) {
        throw_generation_error(env, "llama.cpp context or sampler is not initialized");
        return nullptr;
    }
    if (current_position >= stop_generation_position) {
        return nullptr;
    }

    const auto new_token_id = common_sampler_sample(g_sampler, g_context, -1);
    common_sampler_accept(g_sampler, new_token_id, true);

    g_batch.clear();
    g_batch.add(new_token_id, current_position, 0, true);
    if (llama_process(g_context, LLAMA_PROCESS_TYPE_DECODE, g_batch.get()) != 0) {
        LOGe("%s: llama_decode() failed for generated token", __func__);
        throw_generation_error(env, "llama.cpp failed while decoding a generated token");
        return nullptr;
    }

    current_position++;

    if (llama_vocab_is_eog(llama_model_get_vocab(g_model), new_token_id)) {
        LOGd("id: %d,\tIS EOG!\nSTOP.", new_token_id);
        chat_add_and_format(ROLE_ASSISTANT, assistant_ss.str());
        return nullptr;
    }

    generated_token_count++;

    auto new_token_chars = common_token_to_piece(g_context, new_token_id);
    cached_token_chars += new_token_chars;

    jstring result = nullptr;
    if (is_valid_utf8(cached_token_chars.c_str())) {
        result = env->NewStringUTF(cached_token_chars.c_str());
        LOGv("id: %d,\tcached: `%s`,\tnew: `%s`", new_token_id, cached_token_chars.c_str(), new_token_chars.c_str());

        assistant_ss << cached_token_chars;
        cached_token_chars.clear();
    } else {
        LOGv("id: %d,\tappend to cache", new_token_id);
        result = env->NewStringUTF("");
    }
    return result;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_nativeGeneratedTokenCount(JNIEnv *, jobject) {
    return generated_token_count;
}

static void unload_native_resources() {
    reset_long_term_states(true);
    reset_short_term_states();
    generated_token_count = 0;

    if (g_sampler != nullptr) {
        common_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    g_chat_templates.reset();
    g_batch = common_batch();
    if (g_context != nullptr) {
        llama_free(g_context);
        g_context = nullptr;
    }
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_unload(JNIEnv * /*unused*/, jobject /*unused*/) {
    unload_native_resources();
}

extern "C"
JNIEXPORT void JNICALL
Java_com_arm_aichat_internal_InferenceEngineImpl_shutdown(JNIEnv *, jobject /*unused*/) {
    unload_native_resources();
    llama_backend_free();
}
