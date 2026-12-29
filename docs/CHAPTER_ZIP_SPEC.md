# Axiom Chapter ZIP Archive Specification (v1.1)

This specification defines how to structure chapter `.zip` archives so Axiom loads them fast, keeps every HTML page lightweight and modular, renders animated SVGs cleanly offline, and automatically indexes chapter-specific RAG notes and question metadata.

---

## Recommended Directory Layout

You can package **one chapter per ZIP** (recommended for modular updates) or **multiple chapters inside a subject ZIP** (each in its own `<Subject>/<Chapter>/` subfolder).

```text
chemical_bonding.zip
├── manifest.json              # Chapter metadata, entry point, subject & version
├── index.html                 # Lightweight shell (imports CSS/JS from html/, SVGs from svg/)
├── html/                      # Split CSS, JS, and optional lazy-loaded section partials
│   ├── theme.css
│   ├── chapter.js
│   ├── mode_controller.js     # Reads ?mode=all_over|revise_completely|smart_focus
│   └── sections/
│       ├── 01_lattice.html
│       ├── 02_vsepr.html
│       └── 03_mot.html
├── svg/                       # All vector graphics & animated SVGs
│   ├── born_haber_cycle.svg
│   ├── pcl3f2_tbp.svg
│   └── mot_mixing_anim.svg
├── assets/                    # Raster images, WebP diagrams, Lottie JSON animations
│   ├── lab_spectrum.webp
│   └── orbital_anim.json
├── rag/                       # Chapter-specific RAG files (auto-indexed by Axiom!)
│   ├── formulas_and_traps.md
│   ├── ncert_key_points.txt
│   └── teacher_notes.jsonl
└── questions/                 # Structured Q-bank + cropped images (Allen pipeline compatible)
    ├── metadata.json
    ├── q_001.png
    ├── sol_001.png
    ├── q_002.png
    └── sol_002.png
```

---

## Folder-by-Folder Rules & Best Practices

### 1. `manifest.json` (Root)
Provides clean subject/title metadata so Axiom does not have to guess names from filenames.

```json
{
  "schema_version": "1.1",
  "chapters": [
    {
      "subject": "Chemistry",
      "title": "Chemical Bonding & Molecular Structure",
      "subtitle": "Born–Landé, VSEPR, Bent's Rule & MOT",
      "path": "index.html",
      "rag_dir": "rag/",
      "questions_meta": "questions/metadata.json"
    }
  ]
}
```
> If `manifest.json` is omitted, Axiom automatically discovers `index.html` at the ZIP root (or `<Subject>/<Chapter>/index.html` for multi-chapter ZIPs) and automatically scans any sibling `rag/` folder and `questions/metadata.json`.

### 2. `index.html` & `html/` (Keep Pages Light!)
- **Never inline large SVGs, base64 images, or giant JS bundles into `index.html`.**
- Keep `index.html` as a lean layout shell (`< 30 KB`) that loads stylesheets and scripts from `html/` using relative paths:
  ```html
  <link rel="stylesheet" href="html/theme.css" />
  <script defer src="html/chapter.js"></script>
  ```
- For long chapters (10+ subtopics), split subtopics into `html/sections/*.html` and lazy-load them via `fetch('html/sections/02_vsepr.html')`—Axiom's virtual host `https://axiom.local/zip/<id>/...` supports `fetch()` cleanly offline!
- **Reacting to Axiom's Start Mode:** Read `?mode=` from `window.location.search` (or call `window.AxiomBridge.getStartMode()`):
  - `all_over`: Show full derivations, animations, and all exercises.
  - `revise_completely`: Show condensed theory cards + all solved examples.
  - `smart_focus`: Highlight only high-yield formulas, JEE traps, and marked weak-spot questions.

### 3. `svg/` (Chemical Structures, Reactions & Animations)
- Store every chemical compound, reaction scheme, free-body diagram, and animated vector in `svg/`.
- Reference them via `<img src="svg/pcl3f2_tbp.svg" loading="lazy">` or inline `<object data="svg/mot_mixing_anim.svg" type="image/svg+xml">` so interactive CSS/SMIL animations run at 60 fps without bloating `index.html`.
- Add meaningful `aria-label` or `<title>` text inside SVGs so offline Circle-to-Ask DOM extraction can also read what the diagram represents.

### 4. `assets/` (Images & Animations)
- Prefer **WebP** for raster photos/diagrams (`loading="lazy"`) to keep ZIP sizes small.
- Store animation configs (e.g., Lottie `.json`, sprite sheets) here and load them on demand when scrolled into view (`IntersectionObserver`).

### 5. `rag/` (Chapter-Specific AI Knowledge)
- Drop `.md`, `.txt`, `.json`, or `.jsonl` files here containing:
  - Concise formula sheets and exceptions (e.g., Group 2 sulfate vs. hydroxide solubility trends)
  - Common JEE Mains / Advanced traps
  - Extra teacher derivations not written on the main HTML page
- Axiom automatically chunks and indexes `rag/` when you open the chapter—so both **Gemma 4 31B API** and **Qwen 3B offline** retrieve accurate chapter-specific facts automatically.

### 6. `questions/` (`metadata.json` + Cropped Images)
Designed to plug directly into your Allen JEE extraction pipeline output:

```json
{
  "chapter": "Chemical Bonding",
  "subject": "Chemistry",
  "questions": [
    {
      "id": "CAE001",
      "exercise": "Exercise O-1",
      "type": "single_correct",
      "topic": "VSEPR & Bent's Rule",
      "difficulty": "medium",
      "high_yield": true,
      "question_image": "questions/q_001.png",
      "answer": "B",
      "solution_image": "questions/sol_001.png",
      "hint": "Check axial vs equatorial lone-pair and electronegative substituent placement."
    }
  ]
}
```
- Your HTML page can render questions dynamically by calling `fetch('questions/metadata.json')` and filtering by `high_yield: true` in **Smart Focus** mode.
- Axiom's RAG engine also indexes `questions/metadata.json` (topics, hints, answers) so the AI tutor knows the exact question bank context when you ask for a hint or explanation.

---

## Packaging Checklist
1. Use standard **ZIP (Deflate)** compression (`zip -r chemical_bonding.zip manifest.json index.html html/ svg/ assets/ rag/ questions/`).
2. Avoid nested duplicate root folders unless packaging multiple chapters in one archive.
3. Always use **relative paths** (`svg/ring.svg`, never `/svg/ring.svg` or `file://...`) so every asset resolves identically inside Axiom's WebView and in a desktop browser.
4. Keep individual files modular (`< 500 KB` for HTML/JS/CSS) so mobile WebView loads chapters instantaneously.
