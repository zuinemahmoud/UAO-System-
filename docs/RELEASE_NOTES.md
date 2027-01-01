# Notes de Release — UAO System Android (MFTH Studio)

## État courant : `v13.1.0` (Build `14`) — Phase LOT 0 (Audit)
- **Statut global** : Build Debug compilable et `393/393` tests unitaires JVM verts (`75` suites).
- **Release Play Store** : **Non prête à ce stade** — bloquée par :
  - `isMinifyEnabled = false` en `release` (R8/ProGuard à activer et vérifier au LOT 11),
  - absence de keystore de signature release dans cet environnement,
  - `SystemForegroundService` encore déclaré en `dataSync` au lieu de `mediaProcessing` pour Android 15+ (LOT 4),
  - audit opt-in strict de `SYSTEM_ALERT_WINDOW` et des bibliothèques natives / alignement 16 Ko (LOT 11).
- **Zones protégées** : Moteur UAO-V9 Pro, chaîne MFTH Studio Reference et 8 styles de mastering intacts.
- **Documentation** : voir `docs/UAO_EVOLUTION_WORKBOOK.md` pour l'avancement détaillé lot par lot.
