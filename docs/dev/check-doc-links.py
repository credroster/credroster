#!/usr/bin/env python3
"""Check the relative links in the repository's Markdown: every linked file exists, and every #anchor names a heading.

Run from anywhere: `mise run docs-check`, or `python3 docs/dev/check-doc-links.py`. Exits 1 and lists the broken links.
External links (http, mailto) are not checked.
"""
import os
import re
import subprocess
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
LINK = re.compile(r'\]\(([^)\s]+)\)')
HEADING = re.compile(r'^#{1,6}\s+(.*?)\s*#*\s*$', re.M)
FENCE = re.compile(r'^(```|~~~).*?^\1', re.M | re.S)


def slug(heading):
    """The anchor GitHub, Gitea and Forgejo give a heading."""
    text = re.sub(r'\[([^\]]*)\]\([^)]*\)', r'\1', heading)  # a link in a heading keeps its text
    text = text.strip().lower().replace('`', '').replace('*', '')
    text = re.sub(r'[^\w\- ]', '', text)
    return text.replace(' ', '-')


def anchors(text):
    seen, result = {}, set()
    for heading in HEADING.findall(FENCE.sub('', text)):
        base = slug(heading)
        n = seen.get(base, 0)
        result.add(base if n == 0 else f'{base}-{n}')
        seen[base] = n + 1
    return result


def main():
    files = subprocess.run(['git', 'ls-files', '--cached', '--others', '--exclude-standard', '*.md'], cwd=ROOT,
                           capture_output=True, text=True, check=True).stdout.split()
    files = [f for f in files if 'node_modules/' not in f and os.path.exists(os.path.join(ROOT, f))]
    texts = {f: open(os.path.join(ROOT, f), encoding='utf-8').read() for f in files}
    cache = {}
    broken = []
    for f, text in texts.items():
        for url in LINK.findall(FENCE.sub('', text)):
            if re.match(r'^[a-z][a-z0-9+.-]*:', url):
                continue
            path, _, anchor = url.partition('#')
            target = os.path.normpath(os.path.join(os.path.dirname(f), path)) if path else f
            full = os.path.join(ROOT, target)
            if not os.path.exists(full):
                broken.append(f'{f}: {url} (no such file)')
                continue
            if anchor and target.endswith('.md'):
                if target not in cache:
                    cache[target] = anchors(texts.get(target) or open(full, encoding='utf-8').read())
                if anchor not in cache[target]:
                    broken.append(f'{f}: {url} (no such heading)')
    for line in broken:
        print(line)
    print(f'{len(broken)} broken link(s) in {len(files)} files')
    return 1 if broken else 0


if __name__ == '__main__':
    sys.exit(main())
