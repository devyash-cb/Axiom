# Axiom JEE Study App — Guide (v1.2.0)

## What's New in v1.2.0
1. **Custom Brand Logo**: Adaptive Android launcher icon + Home header logo rendered from your hexagonal geometric SVG.
2. **Performance Analysis Screen + Home Shortcuts**: Dedicated **Analysis** tab plus a direct Bar-Chart shortcut button on every Home chapter card. Classifies every practice attempt into 9 diagnostic archetypes (**Perfect Attempt**, **Slow Win**, **Lucky Guess**, **Rushed Mistake**, **Confused Attempt**, **Wasted Attempt**, **Smart Skip**, **Knowledge Gap**, and **Unreviewed Error**) alongside weakest-first subtopic bars and tag-wise timing vs. ideal time.
3. **HTML Shell & `localStorage` Auto-Migration**: `window.AxiomBridge` natively tracks practice sessions (`startPracticeSession`, `recordQuestionAttempt`, `endPracticeSession`, `saveChapterProgress`) and automatically imports offline `localStorage` data via `window.AxiomProgressSync` whenever a chapter opens. Back-press flushes active practice sessions cleanly before exiting.
4. **Fixed Local `llama.cpp` Speed & WebView Hibernation**:
   - Chunked 128-token prompt prefill with live progress bar and instant cancellation.
   - Recommended 4-thread performance-core default on 8-core ARM64 SoCs to prevent big.LITTLE barrier stalls.
   - Opening AI pauses background WebView animations/timers and (when using local GGUF) unloads WebView to `about:blank` after caching scroll + active topic/tab state, restoring seamlessly on close.
5. **Persistent AI Sessions & 503 Dual-Model Fallback**:
   - Every AI conversation is saved locally and accessible via the **History** drawer inside the AI sheet. Closing and reopening AI on the same chapter resumes the same session.
   - On HTTP `503` (high demand) or `429`, Axiom immediately fails over from `gemma-4-31b-it` to `gemma-3-27b-it` without burning extra RPM/RPD on an overloaded model.
6. **Precision Scoped RAG**: Sends only `Subject`, `Chapter`, active `Topic`, and active `Subtopic` plus top 1–2 RAG excerpts matched strictly to your question or circled region.
7. **Secret Developer Mode (`devyash`)**: Enter `devyash` as your Name in Settings to unlock the **Dev** tab and the hovering draggable **Dev Ball** with a live log console (**Verbose** / **Warning** / **Errors Only**, **Copy All**, long-press single-line copy, **Close**, local 16-token ping test, and 503 failover simulator).
