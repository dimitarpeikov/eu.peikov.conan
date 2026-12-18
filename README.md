# CMT Conan C++ Tools (`eu.peikov.conan.*`)

A multi-module Eclipse plugin suite providing **Conan 2.x** C++ dependency management, Python `venv` management, incremental builder with extension hooks, global & per-project registries/profiles, package update checker & upgrader, recipe editors (`conanfile.py` & `conanfile.txt`), reusable snippets, cheat sheets, feature, target platform, and p2 update site for **Eclipse 2026-12 (Java 25)**.

## Module Structure

| Module | Packaging | Description |
|---|---|---|
| `releng/eu.peikov.conan.target` | `eclipse-target-definition` | Eclipse 2026-12 + CDT 12.7 + JUnit 5 target platform (`.target`) |
| `bundles/eu.peikov.conan.core` | `eclipse-plugin` | Built-in Python/`venv` manager, Conan 2.x CLI service, remote registries, global/project profiles, recipe parser, workspace dependency graph model, SemVer package update/upgrade service, and core extension points |
| `bundles/eu.peikov.conan.builder` | `eclipse-plugin` | `ConanProjectNature`, `ConanIncrementalBuilder`, problem markers, `CMakeConanBuildIntegration`, and `buildHooks` extension point |
| `bundles/eu.peikov.conan.ui` | `eclipse-plugin` | New Conan C++ Project Wizard, one-click toolbar & Configure project activation actions, global preferences, project properties, Workspace & Dependencies view, Package Updates view, Snippets & Templates view, and Conan Console |
| `bundles/eu.peikov.conan.editors` | `eclipse-plugin` | Dedicated `conanfile.txt` and `conanfile.py` editors with syntax highlighting, context-aware autocomplete (including workspace Conan projects), live Conan 2.x validation, and `Ctrl+1` / Problems View quick fixes |
| `bundles/eu.peikov.conan.cheatsheets` | `eclipse-plugin` | Interactive Eclipse Cheat Sheets for setup, dependency upgrades, custom/cross-compile profiles, and remote SSH builds &amp; GDB debugging |
| `bundles/eu.peikov.conan.launch` | `eclipse-plugin` | Local &amp; Remote SSH Run and Remote GDB Debugging (`gdbserver` + SSH `-L` tunnel + automatic DWARF symbol fetch + `set substitute-path` + Eclipse CDT DSF-GDB integration) |
| `features/eu.peikov.conan.feature` | `eclipse-feature` | Installable Eclipse feature bundling all Conan plugins |
| `releng/eu.peikov.conan.updatesite` | `eclipse-repository` | p2 update site (`target/repository`) for installing into Eclipse IDE |
| `tests/eu.peikov.conan.core.tests` | `eclipse-test-plugin` | JUnit 5 tests for JSON parsing, recipe parsing, graph/list parsing, SemVer upgrades, and recipe validation |

## Extension Points

- `eu.peikov.conan.core.environmentProviders` (`IPythonEnvironmentProvider`) — plug in external Python/venv discovery (e.g., PyDev, Conda, Poetry)
- `eu.peikov.conan.core.buildIntegrations` (`IConanBuildIntegration`) — consume generated Conan build files (e.g., CMake, Meson, CDT Managed Build)
- `eu.peikov.conan.core.recipeTemplates` (`IConanTemplateProvider`) — contribute custom Conan snippets/templates to the Snippets view
- `eu.peikov.conan.core.executionBackends` (`IConanExecutionBackend`) — plug in custom local/remote execution transports (OpenSSH, Eclipse Remote, Docker/Podman)
- `eu.peikov.conan.builder.buildHooks` (`IConanBuildHook`) — `preInstall`, `postInstall`, and `onBuildError` builder hooks
- `eu.peikov.conan.launch.launchCustomizers` (`IConanLaunchCustomizer`) — customize remote SSH launch commands and generated `.gdbinit` scripts

## CMake + Ninja + GCC/Clang (Local & Remote over SSH)

- Configure local and remote SSH build targets under **Preferences > Conan C++ > Build Targets & SSH Remotes**.
- Use **Test & Probe Toolchain** to verify Python, `venv`, Conan 2.x, CMake, Ninja, GCC, and Clang on local or remote SSH machines, and **Setup Remote Venv + Conan** to provision a remote Python `venv` with Conan 2.x over SSH.
- Select the build target (`Local` or SSH host), CMake generator (`Ninja`, `Ninja Multi-Config`, `Unix Makefiles`), compiler (`gcc` / `clang`), C++ standard, and build type in **Properties > Conan C++** or the **New Conan C++ Project Wizard**.
- Run **CMake + Ninja Build** from the toolbar or project context menu; for SSH targets, sources sync automatically via `rsync`/`scp`, Conan & CMake/Ninja run remotely, and GCC/Clang/CMake diagnostics are mapped back to clickable Eclipse problem markers.

## Testing & Benchmarking (`test_package`, GTest/GMock & Google Benchmark)

- Scaffold a ready-to-run `test_package/` layout (with `conanfile.py`, `CMakeLists.txt`, GTest + GMock `src/test_main.cpp`, and Google Benchmark `src/bench_main.cpp`) via the **New Conan C++ Project Wizard** or **Conan C++ > Scaffold test_package/**.
- Run `conan create` (`test_package`), `conan test`, filtered GTest/GMock tests (`--gtest_filter`), or Google Benchmarks (`--benchmark_filter`, JSON output) locally or over SSH from the **Conan Tests & Benchmarks** view or project context menu.

## Local Conan Registry & Sonatype Nexus 3 Package Publishing

- Configure push-enabled registries under **Preferences > Conan C++ > Remote Registries** (or project properties):
  - **Local Conan Registry (`conan_server`)**: Start/stop a managed local `conan_server` instance (`http://127.0.0.1:9300`) directly from Eclipse using the active Python `venv`, or point to a local recipes index folder.
  - **Sonatype Nexus 3**: Quick preset for `https://<host>/repository/<conan-hosted>/` with **Login / Test Auth...** using Conan 2.x auth environment variables (credentials are never logged to the console).
- Push packages via **Conan C++ > Push / Upload Package (Local / Nexus)...** or the **Conan Workspace & Dependencies** view toolbar (supports full `conan create` + binary upload or `--only-recipe` export & upload).

## Installing in Eclipse

1. Open **Help > Install New Software...**
2. Add the p2 update site URL:
   - Latest release: `https://dimitarpeikov.github.io/eu.peikov.conan/updates/latest/`
3. Select **Conan C++ Management Tools (CMT)** (`eu.peikov.conan.feature`) and finish the installation.

All release p2 artifacts are PGP-signed (`tycho-gpg-plugin`) with public key `142F713699109FD6A9137E994E1A559D6E9FBF47` embedded in the p2 repository metadata (`pgp.publicKeys`).

## Building with Maven Tycho

```bash
# Build, run JUnit 5 tests, and PGP-sign the p2 update site
mvn clean verify

# Build without PGP signing (e.g. local forks / CI without signing key)
mvn clean verify -Dgpg.skip=true
```

The generated p2 update site is produced at:
`releng/eu.peikov.conan.updatesite/target/repository` (and archived as `releng/eu.peikov.conan.updatesite/target/eu.peikov.conan.updatesite-*.zip`).

## Developing in Eclipse PDE

1. **File > Import > Existing Projects into Workspace** (or **Existing Maven Projects**) and select `/home/mitko/workspace/cmt-2612`.
2. Open `releng/eu.peikov.conan.target/eu.peikov.conan.target.target` and click **Set as Active Target Platform**.
3. Launch a runtime Eclipse via **Run As > Eclipse Application**.
