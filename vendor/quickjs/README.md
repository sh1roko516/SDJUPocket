# QuickJS

Unmodified [QuickJS 2026-06-04 source archive](https://bellard.org/quickjs/quickjs-2026-06-04.tar.xz) under the [MIT license](LICENSE).

SHA-256 `b376e839b322978313d929fd20663b11ba58b75df5a46c126dd19ea2fa70ad2a`.

The Dev shell verifies and unpacks the archive in the CMake build directory. It links only the core interpreter, number conversion, regular expression and Unicode support, and utilities. No shell, OS, file or module-loader bindings are linked. The APK includes the upstream notice in `assets/licenses/quickjs/LICENSE`. When updating the archive, review the release changes, replace the notice and digest, rebuild every ABI, and repeat the isolated process tests.
