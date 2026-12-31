# Axiom v1.3.0 Chapter Archive Specification

Axiom loads self-contained chapter `.zip` archives offline over `https://axiom.local/`.

## Directory Structure

```text
chapter_archive.zip
├── metadata.json          # Required in v1.3.0 — chapter identity, HTML entry & RAG paths
├── index.html             # Main chapter entry page (or custom path via metadata.json)
├── html/                  # Split JS/CSS/sub-pages (keeps index.html lightweight)
├── svg/                   # Chemical structures, reaction diagrams & SVG animations
├── assets/                # Images, animations, fonts
├── rag/
│   ├── fast.md            # Concise Markdown notes indexed for Fast mode (SQLite FTS4)
│   └── depth.md           # Detailed Markdown notes indexed for Thorough mode (SQLite FTS4)
└── questions/
    └── metadata.json      # Question bank metadata (difficulty, ideal_time_sec, tags)
```

## `metadata.json` Schema (v1.3.0)

```json
{
  "chapter_id": "chem_30",
  "chapter_name": "Biomolecules, Polymers and Chemistry in Everyday Life",
  "subject": "Chemistry",
  "branch": "OC",
  "subtitle": "Carbohydrates, Amino Acids, Nucleic Acids & JEE Traps",
  "index_html": "index.html",
  "index_path": "index.html",
  "rag": {
    "fast": "rag/fast.md",
    "depth": "rag/depth.md",
    "extra": []
  },
  "questions_dir": "questions/",
  "assets_dir": "assets/",
  "svg_dir": "svg/",
  "version": "1.3.0"
}
```

## Markdown RAG Formatting Rules (SQLite FTS4)

- Use clear `# Topic`, `## Subtopic`, and `### Sub-subtopic` headings.
- Axiom's `SqliteRagEngine` parses every Markdown section cleanly and stores `(chapter_id, tier, heading_path, title, content)` inside a local SQLite database (`axiom_rag_v1.db`) with full-text indexing.
- **Fast mode** prioritizes `rag/fast.md`; **Thorough mode** prioritizes `rag/depth.md`.
- Up to **8K+ tokens** (including RAG and relevant past chat) are supported natively with unrestricted output length.
