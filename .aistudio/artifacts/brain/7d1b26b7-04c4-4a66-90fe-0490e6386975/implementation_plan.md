# Plan d'évolution multi-phases — UAO System (MFTH Studio)

Un programme progressif en **6 phases vérifiables** pour déboguer, stabiliser, enrichir et interconnecter les **26 modules** d'UAO System, approfondir l'intégration IA hybride (Locale + Hybride), enrichir les **Actions rapides**, les **Options** et l'**Historique des rapports**, tout en ajoutant une véritable section **« À propos de moi »** dédiée à Mahmoud Zuine & MFTH Studio. Chaque phase est compilée, testée unitairement et livrée proprement sans casser les chaînes existantes (`UAO-V9`, `MFTH Reference Chain`, traitement non destructif).

---

### Décisions confirmées & périmètre

> [!IMPORTANT]
> Les choix par défaut recommandés ont été retenus suite à votre validation (« Ok ») : démarrage par le socle **Audio Core & Workflow**, **IA hybride intelligente** dans chaque module, section **À propos de moi** complète (biographie, MFTH Studio, Maroc), et **compilation + tests + APK après chaque phase**.

- **Ordre d'exécution confirmé** : Phase 1 (**Audio Core & Workflow**) → Phase 2 (**Actions rapides & Interconnectivité**) → Phase 3 (**Studio Édition, Vocal, MIDI, Sample, FX, LIVE & Visualizer**) → Phase 4 (**IA hybride, Modèles, SoundCloud & Cover Studio**) → Phase 5 (**Options, Bibliothèque & Rapports historiques**) → Phase 6 (**À propos de moi, Wiki, Accessibilité & Stabilité finale**).
- **Intégration IA dans les modules** : chaque module propose un raccourci d'assistance contextuelle hybride (diagnostic déterministe hors ligne instantané sur les métriques réelles + passage optionnel par le moteur local GGUF / fournisseur configuré, avec aperçu avant application).
- **Section « À propos de moi »** : carte créateur enrichie dans l'écran *Wiki & À propos* présentant le fondateur **Mahmoud Zuine**, l'histoire de **MFTH Studio — Music From The Heart**, l'ancrage **Made in Morocco (2010–2026)**, la philosophie produit (indépendance, respect des originaux, transparence technique) et un accès rapide vers ses projets/outils studio.
- **Vérification entre phases** : exécution complète de la compilation, des tests JVM/Robolectric et du packaging APK/ZIP à la fin de chaque phase pour garantir zéro régression.

---

### 1. Vue d'ensemble & Bénéfices utilisateur

- **Ce que cela apporte** : au lieu d'outils isolés, chaque module communique via un bus d'actions et de calculs unifié (**Workflow**). Un défaut détecté dans *Analyze* ou *Cleaning* peut être envoyé en un geste vers *Master*, *Vocal Studio*, *Export*, *Batch* ou *Rapports*, avec explication IA claire.
- **Fiabilité & confort** : suppression des petits blocages d'état, sécurisation des annulations de tâches longues, cohérence d'affichage sur smartphone compact (ex. Galaxy A05s 4 Go RAM) comme sur tablette, et accessibilité TalkBack / cibles tactiles `>= 48 dp`.
- **Simplicité sans perte de puissance** : les débutants profitent des workflows guidés, des actions rapides en un tap et des résumés lisibles ; les utilisateurs avancés gardent la main sur tous les réglages fins et les métriques techniques.

---

### 2. Expérience utilisateur & Identité visuelle

- **Parcours interconnecté fluide** :
  - Depuis n'importe quel module, l'utilisateur consulte le titre actif, applique un préréglage ou demande une suggestion IA, vérifie l'aperçu des calculs dans **Workflow**, lance le rendu non destructif et retrouve aussitôt le résultat dans **Output** et dans l'**Historique des rapports**.
- **Design & Lisibilité** :
  - Respect strict des **28 thèmes** existants (dont les thèmes à fort contraste), des jetons sémantiques Material 3 et des icônes animées.
  - Cartes hiérarchisées : en-tête de contexte piste, contrôles principaux groupés par intention, états vides explicites avec action immédiate, et indicateurs de progression véridiques (sans fausse barre d'avancement).
- **Identité MFTH Studio dans « À propos de moi »** :
  - Mise en valeur sobre et élégante du fondateur (*Mahmoud Zuine*), du studio (*MFTH Studio — Music From The Heart*), de l'origine (*Made in Morocco*), des valeurs d'ingénierie transparente et du parcours 2010–2026.

---

### 3. Décisions clés & Compromis techniques

- **Enrichissement incrémental en 6 phases** :
  - *Approche choisie* : stabiliser et enrichir module par module avec vérification complète à chaque jalon.
  - *Pourquoi* : évite les régressions silencieuses sur le DSP ou la base locale, et permet de valider immédiatement l'APK sur appareil réel entre deux phases.
  - *Alternative écartée* : tout modifier d'un seul bloc sans jalon intermédiaire (risque trop élevé sur 26 modules).
- **IA Hybride responsable & vérifiable** :
  - *Approche choisie* : séparation stricte entre l'intelligence de coordination (conseils contextuels, explication de métriques, proposition de chaînes de traitement) et les moteurs audio réels (DSP Kotlin, LiteRT, codecs intégrés). Aucun moteur absent n'est simulé.
  - *Pourquoi* : garantit la crédibilité audio et évite les plantages mémoire sur appareils 4 Go RAM en priorisant le calcul déterministe avant de solliciter un LLM.
- **Interconnectivité par contrat commun « Workflow »** :
  - *Approche choisie* : centraliser les propositions de paramètres, le lancement de tâches et l'historique des résultats dans le gestionnaire de workflow existant plutôt que de dupliquer des passerelles entre écrans.
  - *Pourquoi* : chaque nouveau bouton d'envoi ou de transfert vers un autre module bénéficie automatiquement du suivi, de l'annulation, des badges et du journal d'historique.

---

### 4. Plan détaillé des 6 Phases & Architecture

#### Architecture cible d'interconnectivité

```text
┌───────────────────────────────────────────────────────────────────────────┐
│                         UAO SYSTEM — COUCHE STUDIO                        │
├──────────────────────┬──────────────────────────┬─────────────────────────┤
│  Bibliothèque &      │   26 Modules Audio,      │  Actions Rapides (26)   │
│  Lecteur Flottant    │   Création & Analyse     │  & Assistant Vocal      │
└──────────┬───────────┴────────────┬─────────────┴────────────┬────────────┘
           │                        │                          │
           ▼                        ▼                          ▼
┌───────────────────────────────────────────────────────────────────────────┐
│          BUS D'INTERCONNECTIVITÉ & WORKFLOW (Calculs · Diffs · Envoi)     │
│  • Réception piste active / Output · Routage inter-modules en 1 geste     │
│  • Suggestions IA Hybride (Métriques locales + LLM local/API si activé)   │
└──────────┬────────────────────────┬──────────────────────────┬────────────┘
           │                        │                          │
           ▼                        ▼                          ▼
┌──────────────────────┐  ┌──────────────────────┐  ┌──────────────────────┐
│ Moteurs DSP & Codecs │  │ Gestionnaire Tâches  │  │ Historique Rapports  │
│ Non Destructifs      │  │ (Progression / Annul.)│  │ Compare · JSON/TXT/PDF│
└──────────────────────┘  └──────────────────────┘  └──────────────────────┘
```

#### Découpage des 6 phases

- **Phase 1 — Socle Audio Core, Diagnostic & Workflow (Modules 01–08 + Workflow)**
  - Stabilisation, correction de bugs d'état et enrichissement IA + inter-modules sur : *Analyze*, *Cleaning*, *Master V9* (tout en protégeant la *MFTH Reference Chain*), *Enhance*, *Compare A/B*, *Metadata*, *Fingerprint* et *Watermark*.
  - Enrichissement du centre **Workflow** : récapitulatif multi-modules, passage direct d'une analyse vers *Clean* → *Master* → *Export*, vérification de l'espace disque et gestion propre des annulations/erreurs.

- **Phase 2 — Actions Rapides & Interconnectivité transversale (Module 26 + passerelles)**
  - Enrichissement complet des **Actions Rapides** : couverture des 26 modules (contre un sous-ensemble actuellement), chaînes « Enchaînement intelligent » en 1 tap (ex. *Nettoyage + Master Streaming*, *Analyse + Dossier PDF*, *Vocal + De-Ess + Echo*), recherche améliorée, épinglage favoris et historique cliquable pour relancer ou inspecter un module.
  - Ajout d'une barre/carte d'actions contextuelles « Continuer avec… » dans les écrans résultats pour passer d'un module à l'autre sans revenir à l'accueil.

- **Phase 3 — Création, Édition & Traitement Temps Réel (Modules 13–16 & 21–24)**
  - Débogage et enrichissement de *Audio Editor* (raccourcis édition, garde-fous annuler/rétablir, transfert vers *Master*/*Export*), *Vocal Studio* (présets vocaux + contrôle d'intensité), *Sample Studio* (export boucle directe vers *MIDI*/*Éditeur*), *FX Rack*, *MIDI Studio* (synthèse + lecture directe), *Project Manager* (snapshots de session fiables), *LIVE Console* (protection clipping/AudioFocus) et *Visualizer Studio*.
  - Ajout de conseils IA contextuels adaptés à chaque module de création.

- **Phase 4 — Écosystème IA, Modèles, Streaming & Couvertures (Modules 17–19 & 25)**
  - Amélioration de *Scripts & Lyrics / Centre IA* (prompts musicaux structurés liés à la tonalité/BPM du morceau actif, bascule fluide entre IA locale et API), *Model Manager* (vérification RAM disponible / ABI avant chargement, profils rapides), *SoundCloud* (liens officiels, vérification conformité loudness `-14 LUFS / -1 dBTP` avant mise en ligne) et *Cover Studio* (association directe pochette ↔ métadonnées du morceau).

- **Phase 5 — Export, Batch, Presets, Options & Rapports Historiques (Modules 09–12 + Options + Bibliothèque)**
  - **Export & Batch** : préréglages internationaux rapides, vérification post-export SHA-256/peak, file batch résiliente avec réessai unitaire sur échec.
  - **Presets** : catégories claires, aperçu avant application et import/export JSON sécurisé.
  - **Rapports Historiques enrichis** : recherche plein texte, filtres par type d'opération/module et par date, comparaison avant/après visuelle (delta LUFS, True Peak, dynamique), lien direct « Réouvrir le morceau / le module » et export TXT/JSON/PDF sans aucune fuite de secret.
  - **Options enrichies** : navigation par sections encore plus fluide, recherche instantanée dans tous les réglages (IA, Audio, Lecteur flottant, Stockage, Accessibilité, Profils), outils d'entretien (cache, diagnostic, profil portable).

- **Phase 6 — « À propos de moi », Wiki, Accessibilité & Assurance Qualité Finale (Module 20 + Audit global)**
  - Ajout de la nouvelle section structurée **« À propos de moi »** dédiée à **Mahmoud Zuine** (Fondateur, Ingénieur & Créateur — MFTH Studio, Made in Morocco, parcours 2010–2026, vision musicale et technique, crédits transparents et journal des versions).
  - Enrichissement du *Wiki* interactif avec recherche liée à tous les modules et niveaux Débutant / Technique.
  - Passe finale de stabilité globale : vérification TalkBack, cibles `>= 48 dp`, gestion des états vides/erreurs, suite de tests unitaires couvrant les nouveaux flux et génération finale de l'APK et de l'archive ZIP.
