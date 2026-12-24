---
paths:
  - "**/app/src/main/**"
---
# App code
- Keep changes small and in the style of the surrounding code. No AndroidX, no new dependencies.
- Colours and shared view helpers live in `Ui.java`; page builders live in `Kit.java`. Reuse them.
- Touch targets are at least 48dp and text contrast at least 4.5:1.
- UI must work in portrait and landscape, and at font scale 1.3.
