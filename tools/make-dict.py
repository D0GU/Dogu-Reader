#!/usr/bin/env python3
"""Builds assets/dict.db from the WordNet 3.1 archive. Usage: make-dict.py wn.tar.gz assets/dict.db"""
import collections, os, re, sqlite3, sys, tarfile

src, out = sys.argv[1:3]
KIND = {"noun": "noun", "verb": "verb", "adj": "adjective", "adv": "adverb"}
words = collections.defaultdict(dict)
forms = set()
with tarfile.open(src) as tar:
    text = lambda n: tar.extractfile("dict/" + n).read().decode("utf-8", "replace")
    for pos in KIND:
        gloss = {}
        for line in text("data." + pos).splitlines():
            if not line.startswith(" "):
                gloss[line[:8]] = line.split(" | ", 1)[1].strip()
        for line in text("index." + pos).splitlines():
            if line.startswith(" "):
                continue
            f = line.split()
            count = int(f[2])
            words[f[0].replace("_", " ")][pos] = [gloss[o] for o in f[-count:]]  # most common sense first
        for line in text(pos + ".exc").splitlines():
            a = line.split()
            forms.update((a[0].replace("_", " "), b.replace("_", " ")) for b in a[1:])


def entry(senses):
    parts = []
    for pos, glosses in senses.items():
        rows = []
        for i, g in enumerate(glosses[:6], 1):
            meaning = re.split(r'; "', g)[0]
            example = re.search(r'"([^"]+)"', g)
            rows.append(f"{i}. {meaning}" + (f"\n    “{example.group(1)}”" if example else ""))
        parts.append(KIND[pos] + "\n" + "\n".join(rows))
    return "\n\n".join(parts)


if os.path.exists(out):
    os.remove(out)
db = sqlite3.connect(out)
db.execute("CREATE TABLE words(word TEXT PRIMARY KEY, defs TEXT) WITHOUT ROWID")
db.execute("CREATE TABLE forms(form TEXT, word TEXT, PRIMARY KEY(form, word)) WITHOUT ROWID")
db.executemany("INSERT INTO words VALUES(?,?)", sorted((w, entry(s)) for w, s in words.items()))
db.executemany("INSERT INTO forms VALUES(?,?)", sorted(forms))
db.commit()
db.execute("VACUUM")
db.close()
print(f"{len(words)} words, {len(forms)} irregular forms, {os.path.getsize(out) >> 20} MB")
