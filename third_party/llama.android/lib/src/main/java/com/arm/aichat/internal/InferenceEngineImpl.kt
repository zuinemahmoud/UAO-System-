package com.arm.aichat.internal

import android.content.Context
import android.util.Log
import com.arm.aichat.InferenceEngine
import com.arm.aichat.UnsupportedArchitectureException
import com.arm.aichat.internal.InferenceEngineImpl.Companion.getInstance
import dalvik.annotation.optimization.FastNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * JNI wrapper for the llama.cpp library providing Android-friendly access to large language models.
 *
 * This class implements a singleton pattern for managing the lifecycle of a single LLM instance.
 * All operations are executed on a dedicated single-threaded dispatcher to ensure thread safety
 * with the underlying C++ native code.
 *
 * The typical usage flow is:
 * 1. Get instance via [getInstance]
 * 2. Load a model with [loadModel]
 * 3. Send prompts with [sendUserPrompt]
 * 4. Generate responses as token streams
 * 5. Perform [cleanUp] when done with a model
 * 6. Properly [destroy] when completely done
 *
 * State transitions are managed automatically and validated at each operation.
 *
 * @see ai_chat.cpp for the native implementation details
 */
internal class InferenceEngineImpl private constructor(
    private val nativeLibDir: String
) : InferenceEngine {

    companion object {
        private val TAG = InferenceEngineImpl::class.java.simpleName

        @Volatile
        private var instance: InferenceEngine? = null

        /**
         * Create or obtain [InferenceEngineImpl]'s single instance.
         *
         * @param Context for obtaining native library directory
         * @throws IllegalArgumentException if native library path is invalid
         * @throws UnsatisfiedLinkError if library failed to load
         */
        internal fun getInstance(context: Context) =
            instance ?: synchronized(this) {
                val nativeLibDir = context.applicationInfo.nativeLibraryDir
                require(nativeLibDir.isNotBlank()) { "Expected a valid native library path!" }

                try {
                    Log.i(TAG, "Instantiating InferenceEngineImpl,,,")
                    InferenceEngineImpl(nativeLibDir).also { instance = it }
                } catch (e: UnsatisfiedLinkError) {
                    Log.e(TAG, "Failed to load native library from $nativeLibDir", e)
                    throw e
                }
            }

        /**
         * Resets the singleton if native initialization previously failed so a retry can re-probe cleanly.
         */
        internal fun resetIfUninitializedError() {
            synchronized(this) {
                val cur = instance
                if (cur is InferenceEngineImpl && !cur._nativeInitialized && cur._state.value is InferenceEngine.State.Error) {
                    runCatching { cur.destroy() }
                    instance = null
                }
            }
        }
    }

    /**
     * JNI methods
     * @see ai_chat.cpp
     */
    @FastNative
    private external fun init(nativeLibDir: String)

    @FastNative
    private external fun load(modelPath: String): Int

    @FastNative
    private external fun prepare(contextSize: Int): Int

    @FastNative
    private external fun systemInfo(): String

    @FastNative
    private external fun benchModel(pp: Int, tg: Int, pl: Int, nr: Int): String

    @FastNative
    private external fun processSystemPrompt(systemPrompt: String): Int

    @FastNative
    private external fun processUserPrompt(userPrompt: String, predictLength: Int): Int

    @FastNative
    private external fun generateNextToken(): String?

    @FastNative
    private external fun nativeGeneratedTokenCount(): Int

    @FastNative
    private external fun nativeConfigure(
        threads: Int,
        batchSize: Int,
        useMmap: Boolean,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float
    )

    @FastNative
    private external fun nativeLastError(): String

    @FastNative
    private external fun unload()

    @FastNative
    private external fun shutdown()

    private val _state =
        MutableStateFlow<InferenceEngine.State>(InferenceEngine.State.Uninitialized)
    override val state: StateFlow<InferenceEngine.State> = _state.asStateFlow()

    @Volatile
    private var _nativeInitialized = false
    @Volatile
    private var _cancelGeneration = false

    @Volatile
    private var pendingConfig = RuntimeHyperparams()

    private data class RuntimeHyperparams(
        val threads: Int = 4,
        val batchSize: Int = 256,
        val useMmap: Boolean = true,
        val temperature: Float = 0.35f,
        val topP: Float = 0.90f,
        val topK: Int = 40,
        val repeatPenalty: Float = 1.12f
    )

    /**
     * Single-threaded coroutine dispatcher & scope for LLama asynchronous operations
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val llamaDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val llamaScope = CoroutineScope(llamaDispatcher + SupervisorJob())

    init {
        llamaScope.launch {
            try {
                check(_state.value is InferenceEngine.State.Uninitialized) {
                    "Cannot load native library in ${_state.value.javaClass.simpleName}!"
                }
                _state.value = InferenceEngine.State.Initializing
                Log.i(TAG, "Loading native library libai-chat.so from $nativeLibDir...")
                System.loadLibrary("ai-chat")
                init(nativeLibDir)
                _nativeInitialized = true
                _state.value = InferenceEngine.State.Initialized
                Log.i(TAG, "Native library loaded! System info: \n${systemInfo()}")
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "Failed to link native library libai-chat.so", e)
                _nativeInitialized = false
                _state.value = InferenceEngine.State.Error(
                    IllegalStateException(
                        "Failed to link llama.cpp native library (libai-chat.so absent ou incompatible ABI): ${e.message ?: "UnsatisfiedLinkError"}",
                        e
                    )
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load native library", e)
                _nativeInitialized = false
                _state.value = InferenceEngine.State.Error(e)
            }
        }
    }

    override fun configure(
        threads: Int,
        batchSize: Int,
        useMmap: Boolean,
        temperature: Float,
        topP: Float,
        topK: Int,
        repeatPenalty: Float
    ) {
        val cfg = RuntimeHyperparams(
            threads = threads.coerceIn(1, 16),
            batchSize = batchSize.coerceIn(32, 1024),
            useMmap = useMmap,
            temperature = temperature.coerceIn(0f, 2.0f),
            topP = topP.coerceIn(0.05f, 1.0f),
            topK = topK.coerceIn(1, 200),
            repeatPenalty = repeatPenalty.coerceIn(1.0f, 2.0f)
        )
        pendingConfig = cfg
        if (_nativeInitialized) {
            runCatching {
                nativeConfigure(
                    cfg.threads,
                    cfg.batchSize,
                    cfg.useMmap,
                    cfg.temperature,
                    cfg.topP,
                    cfg.topK,
                    cfg.repeatPenalty
                )
            }
        }
    }

    override fun abortGeneration() {
        _cancelGeneration = true
    }

    /**
     * Load the LLM
     */
    override suspend fun loadModel(pathToModel: String, contextSize: Int) =
        withContext(llamaDispatcher) {
            if (_state.value is InferenceEngine.State.ModelReady ||
                (_state.value is InferenceEngine.State.Error && _nativeInitialized)
            ) {
                runCatching { unload() }
                _state.value = InferenceEngine.State.Initialized
            }
            val currentState = _state.value
            if (currentState is InferenceEngine.State.Error && !_nativeInitialized) {
                throw currentState.exception
            }
            check(currentState is InferenceEngine.State.Initialized) {
                "Cannot load model in ${currentState.javaClass.simpleName}!"
            }
            require(contextSize in InferenceEngine.MIN_CONTEXT_SIZE..InferenceEngine.MAX_CONTEXT_SIZE) {
                "Context size must be between ${InferenceEngine.MIN_CONTEXT_SIZE} and ${InferenceEngine.MAX_CONTEXT_SIZE} tokens"
            }

            try {
                File(pathToModel).let {
                    require(it.exists()) { "File not found" }
                    require(it.isFile) { "Not a valid file" }
                    require(it.canRead()) { "Cannot read file" }
                }

                val cfg = pendingConfig
                nativeConfigure(
                    cfg.threads,
                    cfg.batchSize,
                    cfg.useMmap,
                    cfg.temperature,
                    cfg.topP,
                    cfg.topK,
                    cfg.repeatPenalty
                )

                Log.i(TAG, "Loading GGUF model from private app storage (ctx=$contextSize, mmap=${cfg.useMmap}).")
                _state.value = InferenceEngine.State.LoadingModel
                load(pathToModel).let { code ->
                    if (code != 0) {
                        val detail = runCatching { nativeLastError() }.getOrNull().orEmpty()
                        throw UnsupportedArchitectureException(
                            detail.ifBlank { "Unsupported or incompatible GGUF model (code $code)" }
                        )
                    }
                }
                prepare(contextSize).let { code ->
                    if (code != 0) {
                        val detail = runCatching { nativeLastError() }.getOrNull().orEmpty()
                        throw IOException(
                            detail.ifBlank { "Failed to prepare inference context (ctx=$contextSize)" }
                        )
                    }
                }
                Log.i(TAG, "Model loaded!")
                _cancelGeneration = false
                _state.value = InferenceEngine.State.ModelReady
            } catch (e: Exception) {
                Log.e(TAG, e.message ?: "Error loading model", e)
                if (_nativeInitialized) {
                    runCatching { unload() }
                }
                _state.value = InferenceEngine.State.Error(e)
                throw e
            }
        }

    /**
     * Process the plain text system prompt
     */
    override suspend fun setSystemPrompt(prompt: String) =
        withContext(llamaDispatcher) {
            require(prompt.isNotBlank()) { "Cannot process empty system prompt!" }
            check(_state.value is InferenceEngine.State.ModelReady) {
                "Cannot process system prompt in ${_state.value.javaClass.simpleName}!"
            }

            Log.i(TAG, "Sending system prompt...")
            _state.value = InferenceEngine.State.ProcessingSystemPrompt
            processSystemPrompt(prompt).let { result ->
                if (result != 0) {
                    val detail = runCatching { nativeLastError() }.getOrNull().orEmpty()
                    RuntimeException(detail.ifBlank { "Failed to process system prompt: $result" }).also {
                        _state.value = InferenceEngine.State.Error(it)
                        throw it
                    }
                }
            }
            Log.i(TAG, "System prompt processed! Awaiting user prompt...")
            _state.value = InferenceEngine.State.ModelReady
        }

    /**
     * Send plain text user prompt to LLM, which starts generating tokens in a [Flow]
     */
    override fun sendUserPrompt(
        message: String,
        predictLength: Int,
    ): Flow<String> = flow {
        require(message.isNotEmpty()) { "User prompt discarded due to being empty!" }
        check(_state.value is InferenceEngine.State.ModelReady) {
            "User prompt discarded due to: ${_state.value.javaClass.simpleName}"
        }

        _cancelGeneration = false
        try {
            Log.i(TAG, "Sending user prompt...")
            _state.value = InferenceEngine.State.ProcessingUserPrompt

            processUserPrompt(message, predictLength).let { result ->
                if (result != 0) {
                    val detail = runCatching { nativeLastError() }.getOrNull().orEmpty()
                    Log.e(TAG, "Failed to process user prompt ($result): $detail")
                    throw IOException(detail.ifBlank { "llama.cpp failed to process the user prompt ($result)" })
                }
            }

            Log.i(TAG, "User prompt processed. Generating assistant prompt...")
            _state.value = InferenceEngine.State.Generating
            while (!_cancelGeneration) {
                generateNextToken()?.let { utf8token ->
                    if (utf8token.isNotEmpty()) emit(utf8token)
                } ?: break
            }
            if (_cancelGeneration) {
                Log.i(TAG, "Assistant generation aborted per requested.")
            } else {
                Log.i(TAG, "Assistant generation complete. Awaiting user prompt...")
            }
            _state.value = InferenceEngine.State.ModelReady
        } catch (e: CancellationException) {
            Log.i(TAG, "Assistant generation's flow collection cancelled.")
            _state.value = InferenceEngine.State.ModelReady
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error during generation!", e)
            _state.value = InferenceEngine.State.Error(e)
            throw e
        }
    }.flowOn(llamaDispatcher)

    override suspend fun generatedTokenCount(): Int =
        withContext(llamaDispatcher) {
            check(_state.value is InferenceEngine.State.ModelReady) {
                "Token count is unavailable in ${_state.value.javaClass.simpleName}"
            }
            nativeGeneratedTokenCount()
        }

    /**
     * Benchmark the model
     */
    override suspend fun bench(pp: Int, tg: Int, pl: Int, nr: Int): String =
        withContext(llamaDispatcher) {
            check(_state.value is InferenceEngine.State.ModelReady) {
                "Benchmark request discarded due to: $state"
            }
            Log.i(TAG, "Start benchmark (pp: $pp, tg: $tg, pl: $pl, nr: $nr)")
            _state.value = InferenceEngine.State.Benchmarking
            benchModel(pp, tg, pl, nr).also {
                _state.value = InferenceEngine.State.ModelReady
            }
        }

    /**
     * Unloads the model and frees resources, or reset error states
     */
    override fun cleanUp() {
        _cancelGeneration = true
        runBlocking(llamaDispatcher) {
            when (val state = _state.value) {
                is InferenceEngine.State.Initialized -> Unit
                is InferenceEngine.State.ModelReady -> {
                    Log.i(TAG, "Unloading model and free resources...")
                    _state.value = InferenceEngine.State.UnloadingModel
                    unload()
                    _state.value = InferenceEngine.State.Initialized
                    Log.i(TAG, "Model unloaded!")
                }

                is InferenceEngine.State.Error -> {
                    if (_nativeInitialized) {
                        runCatching { unload() }
                        _state.value = InferenceEngine.State.Initialized
                        Log.i(TAG, "States reset!")
                    } else {
                        throw IllegalStateException("Native runtime failed to initialize")
                    }
                }

                else -> {
                    if (_nativeInitialized) {
                        runCatching { unload() }
                        _state.value = InferenceEngine.State.Initialized
                    } else {
                        throw IllegalStateException("Cannot unload model in ${state.javaClass.simpleName}")
                    }
                }
            }
        }
    }

    /**
     * Cancel all ongoing coroutines and free GGML backends
     */
    override fun destroy() {
        _cancelGeneration = true
        runBlocking(llamaDispatcher) {
            if (_nativeInitialized) {
                when (_state.value) {
                    is InferenceEngine.State.Uninitialized -> {}
                    is InferenceEngine.State.Initialized -> shutdown()
                    else -> {
                        runCatching { unload() }
                        shutdown()
                    }
                }
                _nativeInitialized = false
            }
        }
        llamaScope.cancel()
    }
}
