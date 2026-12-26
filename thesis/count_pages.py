# /// script
# requires-python = ">=3.14"
# dependencies = ["pypandoc-binary==1.17"]
# ///

"""Report character-based page equivalents, excluding tables and inline code."""

import argparse
import json
import subprocess
import unicodedata
from collections.abc import Iterator
from pathlib import Path

import pypandoc

CHARACTERS_PER_PAGE = 2400
DEFAULT_THESIS = Path(__file__).with_name("main.tex")


def inline_text(inlines: list[object], notes: list[str]) -> str:
    parts = []
    for inline in inlines:
        match inline:
            case {"t": "Str", "c": str(text)}:
                parts.append(text)
            case {"t": "Space" | "SoftBreak" | "LineBreak"}:
                parts.append(" ")
            case {"t": "Strong" | "Emph" | "Underline" | "SmallCaps"
                       | "Strikeout" | "Superscript" | "Subscript", "c": list(children)}:
                parts.append(inline_text(children, notes))
            case {"t": "Span", "c": [_, list(children)]}:
                parts.append(inline_text(children, notes))
            case {"t": "Link", "c": [[_, _, list(attributes)], list(children), _]}:
                if "reference-type" not in dict(attributes):
                    parts.append(inline_text(children, notes))
            case {"t": "Quoted", "c": [{"t": quote_type}, list(children)]}:
                left, right = ("‘", "’") if quote_type == "SingleQuote" else ("“", "”")
                parts.extend((left, inline_text(children, notes), right))
            case {"t": "Note", "c": list(blocks)}:
                notes.extend(text_parts(blocks))
    return "".join(parts)


def text_parts(node: object) -> Iterator[str]:
    match node:
        case list(children):
            for child in children:
                yield from text_parts(child)
        case {"t": "Plain" | "Para", "c": list(inlines)} | {
            "t": "Header", "c": [_, _, list(inlines)]
        }:
            notes: list[str] = []
            yield inline_text(inlines, notes)
            yield from notes
        case {"t": "DefinitionList", "c": list(items)}:
            for term, definitions in items:
                yield from text_parts({"t": "Plain", "c": term})
                yield from text_parts(definitions)
        case {"t": "Table"}:
            pass
        case {"t": "Div" | "BlockQuote" | "BulletList" | "OrderedList"
                   | "Figure", "c": children}:
            yield from text_parts(children)


def normalize(text: str) -> str:
    return unicodedata.normalize("NFC", " ".join(text.split()))


def chapter_counts(blocks: list[object]) -> Iterator[tuple[str, int]]:
    title = None
    parts: list[str] = []
    started = False

    for block in blocks:
        match block:
            case {"t": "Header", "c": [1, _, list(inlines)]}:
                heading = normalize(inline_text(inlines, []))
                if not started:
                    if heading != "Introduction":
                        continue
                    started = True
                else:
                    yield title, len(normalize(" ".join(parts)))
                    if title == "Conclusion":
                        return
                title = heading
                parts = []
        if started:
            parts.extend(text_parts(block))

    if title is not None:
        yield title, len(normalize(" ".join(parts)))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("thesis", type=Path, nargs="?", default=DEFAULT_THESIS)
    args = parser.parse_args()
    source = args.thesis.resolve()
    try:
        pandoc = pypandoc.get_pandoc_path()
        result = subprocess.run(
            [pandoc, "--from=latex", "--to=json", "--fail-if-warnings", "--", source.name],
            cwd=source.parent,
            check=True,
            capture_output=True,
            encoding="utf-8",
        )
    except OSError as error:
        parser.exit(1, f"Could not run Pandoc: {error}\n")
    except subprocess.CalledProcessError as error:
        parser.exit(1, f"Could not parse {source}:\n{error.stderr}")

    counts = list(chapter_counts(json.loads(result.stdout)["blocks"]))
    if not counts:
        parser.exit(1, f"No chapters found in {source}.\n")
    counts.append(("Total", sum(characters for _, characters in counts)))
    width = max(len(title) for title, _ in counts)
    for title, characters in counts:
        pages = characters / CHARACTERS_PER_PAGE
        print(f"{title:<{width}}  {pages:6.2f} pages  ({characters:,} characters)")


if __name__ == "__main__":
    main()
