# Axiom — Offline + Hybrid JEE Study & AI Companion

Axiom is a Kotlin + Jetpack Compose Android application designed for distraction-free JEE (Physics, Chemistry, Mathematics) study from modular HTML chapter archives, paired with a **Hybrid AI Tutor** that seamlessly switches between **Google AI Studio (`gemma-4-31b-it`)** when online and **on-device `llama.cpp` GGUF inference** when offline.

---

## Core Architecture

### 1. Home & Chapter Flow
- **Subject & Chapter Library:** Dynamically indexes chapters from one or more user-attached `.zip` archives (plus optional built-in starter chapters).
- **Chapter Start Modes:** Tapping any chapter opens a confirmation sheet with three modes passed to the HTML page via `?mode=<id>` and `window.AxiomBridge.getStartMode()`:
  - **All Over (`all_over`):** Fresh walkthrough from the start.
  - **Revise Completely (`revise_completely`):** Full-chapter review sweep across all concepts and problems.
  - **Smart Focus (`smart_focus`):** High-yield sprint targeting weak spots, key traps, and marked doubts.

### 2. Offline-First HTML Serving
- Chapter ZIPs are served directly through `WebViewClient.shouldInterceptRequest` on the virtual origin `https://axiom.local/zip/<zipId>/<path>`.
- Relative links to `html/` (CSS/JS), `svg/` (chemical structures, reaction animations, physics diagrams), `assets/` (images/animations), and `questions/` (question/solution images and `metadata.json`) resolve cleanly offline with accurate MIME types and zero CORS issues.

### 3. Hovering Draggable AI Orb — Two Ways to Ask
| Gesture | Action | What Gets Sent to AI |
| :--- | :--- | :--- |
| **Tap (Click)** | Opens the AI Assistant modal | Current chapter metadata + optional page text + local RAG chunks |
| **Long-Press** | Launches **Circle to Ask** overlay over the WebView | User draws a freehand loop around any region; Axiom captures **both** a cropped PNG screenshot of that bounding box (for multimodal API mode) and the extracted HTML/SVG text inside the box (for offline text models) |

### 4. Hybrid AI Engine Routing
- **Online-First API Mode:** When an active internet connection is detected **and** a Google AI Studio API key is saved in Settings (with *Auto-use API when online* enabled), Axiom routes requests to `gemma-4-31b-it` via the Gemini REST API—supporting both text and **Circle-to-Ask image crops**.
- **Automatic Offline Fallback:** If there is no internet connection or no API key is configured, Axiom automatically falls back to the local `.gguf` model via native `llama.cpp` JNI.
- **Zero-Copy Local Models:** In Settings, choosing a local model folder resolves its POSIX path on device storage (`/storage/emulated/0/...`) and memory-maps (`mmap`) `.gguf` files directly in place—**0 MB copied** into app storage.

### 5. Response Depth Modes: Fast, Thorough, and Auto
Selectable directly inside the AI Assistant modal:
- **Fast:** Concise, low-latency answer (tight token cap and punchy formatting) for quick unblocking while reading.
- **Thorough:** Detailed, step-by-step JEE-level explanation with derivations, intuition, edge cases, and examples.
- **Auto:** Immediately generates and shows the **Fast** reply first, then automatically runs the **Thorough** pass in the background and posts a follow-up card: *"That response was fast — here is a thorough explanation:"* once ready.

### 6. Two-Layer Local RAG Engine
Axiom runs a pure-Kotlin offline **BM25** retriever across two layers without needing an external vector database:
1. **Global RAG Sources:** Notes, Markdown files, JSON/JSONL question banks, CSVs, or entire folders configured in Settings.
2. **Chapter-Bundled RAG:** Any files inside a chapter archive's `rag/` folder and `questions/metadata.json` are automatically indexed when that chapter opens, keeping retrieval tightly scoped to the active topic.

In **API mode**, RAG still runs 100% locally on the phone—only the top-K matched snippets are injected into the API request, keeping token usage low and well within TPM limits.

---

## GitHub Actions Build Workflow

1. Place `extract-app.yml` and `build-apk.yml` in `.github/workflows/`.
2. Upload `axiom-jee-app.zip` to your repository root and run **Extract App from ZIP** from the Actions tab.
3. Run **Build Axiom APK** manually anytime, or edit and push `track.json` (`version_name`, `version_code`, `llama_cpp_tag`) to trigger an automatic cached build.
