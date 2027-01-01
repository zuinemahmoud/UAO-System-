# Cahier des Charges — UAO System Android (MFTH Studio)

## 1. Objectif et périmètre
Évolution, stabilisation, optimisation et préparation Release de l'application existante **UAO System Android (MFTH Studio)** (`com.aistudio.uaosystem.kqzmbx`, v`13.1.0`, build `14`). Il ne s'agit ni d'une réécriture ni d'une maquette.

- **Mode A** : « Écoute & Bibliothèque »
- **Mode B** : « Studio & Édition »
- **Modules** : **26 modules actifs** (`ModuleType` 01 à 26 — aucun ne doit être supprimé)
- **Appareil de référence** : Samsung Galaxy A05s (Android 15, 4 Go RAM). Cible : 2 à 8 Go RAM.
- **Langues** : Français (`fr`), Anglais (`en`), Arabe (`ar`, support RTL complet).

## 2. Exigences non négociables
1. Aucun bouton fictif, traitement simulé, mesure inventée, TODO ou valeur factice.
2. Conservation des fonctionnalités, données, préférences et presets existants.
3. Migrations Room explicites uniquement — jamais `fallbackToDestructiveMigration`.
4. **Zéro dépendance Firebase / Gemini** dans Gradle ou le code applicatif.
5. Tout nouveau texte visible dans `strings.xml` en FR, EN et AR avec mise en page RTL correcte.
6. Architecture modulaire et testable : un pipeline de traitement unique et un modèle de résultat unique partagés.
7. Respect des **zones protégées** : `UaoV9MasteringEngine`, `MfthReferenceChain` et les 8 styles (`UNIVERSAL`, `FIRE`, `CLARITY`, `TAPE`, `NATURAL`, `CINEMATIC`, `SPATIAL`, `PUNCH`) — aucune altération sonore sans accord explicite.

## 3. Lots fonctionnels
- **LOT 0** `[DONE]` : Audit de référence, compilation/tests de base, documentation.
- **LOT 1** `[TODO]` : Cleaning (32-bit float par blocs, état des filtres, dithering TPDF en fin de chaîne sur réduction de profondeur, profils Light/Balanced/Deep/Custom, parcours guidé analyser→proposer→valider→traiter→réanalyser→comparer).
- **LOT 2** `[TODO]` : Analyse & mastering (BS.1770, EBU R128, Tech 3342 LRA `-20 LU`, True Peak 4×, balance G/D, références rapides).
- **LOT 3** `[TODO]` : Modes non destructif (défaut) et destructif (opt-in SAF/MediaStore, sauvegarde, vérification d'intégrité, rollback).
- **LOT 4** `[TODO]` : Batch Queue persistée en Room, `mediaProcessing` FGS (Android 15+), pause/reprise/annulation/retry.
- **LOT 5** `[TODO]` : Bibliothèque, actions rapides, menu flottant (table action→code→test).
- **LOT 6** `[TODO]` : Pop-up, rapports, onglet Output (mesures vs estimations, sources/dates).
- **LOT 7** `[TODO]` : IA locale (« UAO Smart Intelligence Engine »), Keystore vérifié, compatibilité RAM/CPU.
- **LOT 8** `[TODO]` : Performance & stabilité (profils `FAST/BALANCED/QUALITY/CUSTOM`, traitement par blocs).
- **LOT 9** `[TODO]` : Thèmes (+11 demandés, WCAG ≥ 4.5:1), logo (arbitrage bao vs « uao »), splash Android 12+.
- **LOT 10** `[TODO]` : Wiki & guide interactif (10 tutoriels débutants).
- **LOT 11** `[TODO]` : Validation globale, R8/ProGuard, alignement 16 Ko, Release APK/AAB.

## 4. Critères de « terminé »
Un élément est `[TESTED]` uniquement s'il est accessible dans l'UI, relié au moteur, produit un résultat observable, gère erreurs et annulation, persiste si nécessaire, passe un test automatisé avec sortie réelle et est documenté. Sinon, `[DONE]` au mieux avec les manques explicites.
