# Fonts in the app

Letters for the page of a book (⋯ → The page). Both are under the SIL Open Font License 1.1. The files are unchanged, only renamed as Android wants it;
OpenDyslexic has a reserved name, which a changed file (also one with letters taken out) may not carry. `FontFilesTest` checks the SHA-256 of each.

| Font | Source | Files |
|---|---|---|
| Atkinson Hyperlegible (Braille Institute of America) | `github.com/google/fonts`, commit `5e5a3e04a1af8effa6e5708e4e963a49faff93ab`, `ofl/atkinsonhyperlegible/` | regular, italic, bold, bold italic (`.ttf`), 0.22 MB |
| OpenDyslexic (Abbie Gonzalez) | `github.com/antijingoist/opendyslexic`, commit `1824da5c0e41dc3e13ffc7f3a636dcaf695d61b7`, `compiled/` | regular, italic, bold, `BoldItalic` (`.otf`), 0.79 MB |

Licence texts: `app/src/main/assets/licenses/atkinson-hyperlegible-OFL.txt` and `opendyslexic-OFL.txt`, listed in Settings → Licenses.
Signs that a font lacks come from the phone's serif.
