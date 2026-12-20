native-cli

This module packages native CLI runtimes for the Android app (Python first).
It owns:
- build-time extraction of CLI archives into assets/jniLibs
- runtime setup helpers (symlinks, manifest-driven lib-dynload)

Future: additional CLI runtimes can be added here without changing the app module.
