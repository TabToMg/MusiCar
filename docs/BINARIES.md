# Prebuilt files

[← README](../README.md)

**Build from source** ([README](../README.md#build-from-source)). The repository holds no compiled or third-party binaries.

## Removed from the source tree

Until commit `1ad2b65`, the repository held the files below. They were produced on the author's own Windows machine on 29 March 2026. No CI system built them, and they were not signed. They were removed from the current tree because they were not reproducible, not needed to build MusiCar, and in two cases not MusiCar at all. **The history is unchanged**: each file is still in commit `1ad2b65`.

| File | What it was | SHA-256 |
|---|---|---|
| `dist/Musicar2.jar` | Runnable JAR built in NetBeans, compiled for Java 26 (class file version 70) | `d93dffd7b0077b7ea81732667b7b2eddb6b41867e9c95c6ed3ecc03f32f6f380` |
| `dist/Musicar2.zip` | Classes only, without the images; an earlier packaging attempt | `9f84a0b4f82131f5ed0a5a26d0868e0d6bb78fc632975391213fbffd16a83dfd` |
| `dist/lib/AbsoluteLayout.jar` | The NetBeans AbsoluteLayout library (2016 build), copied by the IDE; not used, because the project compiles its own `src/org/netbeans/lib/awtextra/` | `80801a2e6377d290f47199dc12c472ad101062d19194248862142351762e3d7c` |
| `jar.exe` | The `jar` tool from JDK 25.0.2, copied from a local JDK; not part of MusiCar | `0706893c0c4262ecb4d8bfa38f1a90ebd0b6f61d332319e124f56f98c7317231` |
| `build/` | Local build output and an IDE screenshot | — |
| `build.xml` | A Launch4j configuration (it wraps a JAR in a Windows `.exe`) with paths on the author's machine; not an Ant build file | — |
| `nbproject/`, `manifest.mf`, `manifest_ejecutable.mf`, `src/Images/Thumbs.db`, `README.txt` | NetBeans settings, manual JAR manifests, a Windows thumbnail cache and an outdated readme | — |

## Future binaries

A runnable JAR comes from `mvn package` (`target/musicar-<version>.jar`). If binaries are offered again, they will be attached to a GitHub Release, built from a tagged commit, with their SHA-256 listed in the release notes. No release has been published yet.
