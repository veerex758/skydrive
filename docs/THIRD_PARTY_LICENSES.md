# SpaceDrive third-party software and model register

This is a starting register, not a substitute for the shipped dependency licence report. Re-check each licence and any bundled notice at every release.

| Component | Purpose | Current version / source | Recorded licence |
| --- | --- | --- | --- |
| LiteRT-LM Android | On-device language model runtime | 0.19.0 · Google AI Edge | Apache 2.0 |
| Qwen3 0.6B dynamic INT4 | Downloadable local language model | litert-community/Qwen3-0.6B | Apache 2.0 |
| AndroidX Room | Local structured persistence | 2.8.5 | AndroidX licence terms |
| org.json | JSON parser used by unit tests | 20261213 | Public Domain |

The Qwen3 model is downloaded after user action and is not bundled in the application package. Its published model file must pass the pinned SHA-256 verification before loading.

Release gate:
- Generate a dependency licence inventory from the resolved Gradle dependency graph.
- Include Apache 2.0 licence text and copyright notices for LiteRT-LM and Qwen3 where required.
- Review indirect transitive dependencies and AndroidX notice requirements.
- Record exact dependency versions and model file hash alongside each shipped build.
