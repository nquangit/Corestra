"""Copy USAGE.md and guides/*.md into a GitHub wiki checkout, rewriting .md links to wiki page names.

Usage:
    git clone https://github.com/nquangit/Corestra.wiki.git ../Corestra.wiki
    python .github/scripts/sync_wiki.py ../Corestra.wiki
    cd ../Corestra.wiki && git add -A && git commit -m "Sync docs" && git push

Home.md and _Sidebar.md are maintained in the wiki itself; add a sidebar entry for any new guide.
"""
import pathlib
import re
import sys

REPO = pathlib.Path(__file__).resolve().parents[2]
NAMES = {"TOTP": "TOTP", "JSON_EXTRACTION": "JSON-Extraction"}


def page(stem):
    return NAMES.get(stem) or "-".join(w.capitalize() for w in stem.split("_"))


def fix_links(text):
    text = re.sub(r"\]\((?:\.\./)?USAGE\.md", "](Usage-Guide", text)
    return re.sub(r"\]\((?:guides/)?([A-Z_]+)\.md", lambda m: "](" + page(m.group(1)), text)


def main(wiki):
    if not (wiki / ".git").exists():
        sys.exit(f"{wiki} is not a wiki git checkout")
    sources = {"Usage-Guide": REPO / "USAGE.md"}
    sources.update({page(g.stem): g for g in sorted((REPO / "guides").glob("*.md"))})
    for name, src in sources.items():
        text = fix_links(src.read_text(encoding="utf-8"))
        leftover = re.findall(r"\]\([^)]*\.md[^)]*\)", text)
        if leftover:
            sys.exit(f"{src.name}: unconverted links {leftover}")
        (wiki / f"{name}.md").write_text(text, encoding="utf-8", newline="\n")
    print(f"wrote {len(sources)} pages to {wiki}")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(pathlib.Path(sys.argv[1]))
