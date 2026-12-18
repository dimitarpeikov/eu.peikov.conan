# Eclipse Marketplace Listing Metadata

Use these ready-to-paste fields when creating the listing at https://marketplace.eclipse.org/.

## Basic Information

- **Title:** CMT Conan C++ Tools
- **Summary:** Full Conan 2.x C++ dependency management, recipe editors, CMake + Ninja local/remote SSH builds, remote GDB debugging, GTest/Benchmark runner, and Nexus/local registry publishing for Eclipse CDT.
- **License:** Eclipse Public License 2.0 (EPL-2.0)
- **Organization / Vendor:** `eu.peikov`
- **Status:** Beta *(or Production/Stable)*
- **Website / Homepage URL:** `https://github.com/dimitarpeikov/eu.peikov.conan`
- **Support / Issue Tracker URL:** `https://github.com/dimitarpeikov/eu.peikov.conan/issues`
- **Source Code URL:** `https://github.com/dimitarpeikov/eu.peikov.conan`
- **Categories:** C/C++ Development, Build and Deploy, Editor, Tools
- **Tags:** `conan`, `conan2`, `c++`, `cmake`, `ninja`, `cdt`, `gdb`, `remote`, `ssh`, `gtest`, `nexus`

## Description

**CMT Conan C++ Tools (`eu.peikov.conan.*`)** brings complete **Conan 2.x** C++ workflow support to Eclipse IDE:

- **Dedicated Recipe Editors (`conanfile.py` & `conanfile.txt`):** Syntax highlighting (light & dark themes), context-aware package & SemVer range autocomplete (including workspace projects), live Conan 2.x validation, and `Ctrl+1` / Problems View quick fixes for transitive dependency conflicts.
- **Workspace Dependency & Package Views:** Inspect declared and resolved dependency graphs across workspace projects, browse local cache and remote registries, check/apply package updates, and simulate multi-layer upgrade impact.
- **Python `venv` & Incremental Builder:** Built-in Python `venv` management for Conan 2.x, automatic `conan install` / build integration, optional patch version auto-increment, and extensible builder hooks.
- **CMake + Ninja + GCC/Clang (Local & Remote SSH):** Configure local or remote SSH toolchains, sync sources over SSH, and map remote compiler/CMake diagnostics back to Eclipse problem markers.
- **Testing & Benchmarking:** Scaffold `test_package/`, run `conan create` / `conan test`, and inspect GTest/GMock and Google Benchmark reports in the Conan Tests & Benchmarks view.
- **Local Registry & Sonatype Nexus 3 Publishing:** Run a local `conan_server` or publish packages directly to hosted Conan registries.
- **Remote Run & GDB Debugging:** Launch binaries over SSH and attach Eclipse CDT DSF-GDB via `gdbserver` + SSH tunnel with automatic symbol fetch.

## Solution / Installable Unit (p2 Update Site)

- **Update Site URL:** `https://dimitarpeikov.github.io/eu.peikov.conan/updates/latest/`
- **Versioned URL (example):** `https://dimitarpeikov.github.io/eu.peikov.conan/updates/0.1.0/`
- **Feature / IU ID (Required):** `eu.peikov.conan.feature` *(p2 IU: `eu.peikov.conan.feature.feature.group`)*
- **Supported Platforms:** Linux (x86_64), Windows (x86_64), macOS (aarch64)
- **Target Eclipse / Java:** Eclipse 2026-12 / Java 25
- **PGP Signing Key:** `142F713699109FD6A9137E994E1A559D6E9FBF47` (`4E1A559D6E9FBF47`, embedded in `artifacts.xml` via `pgp.publicKeys`)

## Assets

- **Logo (`110×80` PNG):** `docs/marketplace/logo-110x80.png`
- **Screenshots (`docs/marketplace/screenshots/`):**
  1. `conanfile_package_version_autocomplete.png` — `conanfile.py` editor with interactive Conan 2.x package version & SemVer range autocomplete
  2. `conan_workspace_dependencies.png` — Conan Workspace & Dependencies view showing declared & `test_package` requirements across projects
  3. `conan_package_local_expanded.png` — Conan Packages view inspecting local cached recipes and package versions
  4. `conan_package_remote.png` — Browsing remote Conan registries and package metadata directly inside Eclipse
  5. `conan_test_report.png` — Conan Tests & Benchmarks view showing GTest/GMock and Google Benchmark results
  6. `conan_snippets.png` — Conan Snippets & Templates view for inserting Conan 2.x recipe blocks
  7. `conan_settings_general.png` — Conan C++ global preferences (venv, profiles, auto-build, patch bump)
  8. `conan_settings_registries.png` — Remote Registries & Sonatype Nexus 3 / local `conan_server` configuration
  9. `conan_package_local.png` — Compact local Conan package list view
