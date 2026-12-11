#!/usr/bin/env python3
"""A release's NOTES.md as Discord messages (Discord stops a message at 2,000 characters).
   python3 tools/discord.py dist/v<version>/NOTES.md
Short notes: one file, discord.txt. Long: discord-1.txt, discord-2.txt, ... beside NOTES.md, cut only
between sections (a line that is a **Heading**); a section too long for one message goes on over
several, between its lines, as "**Heading** (continued)"."""
import os, re, sys

LIMIT = 1950  # under Discord's 2,000, with room to spare

def sections(text):
    out, cur = [], []
    for line in text.strip().split("\n"):
        if re.fullmatch(r"\*\*[^*]+\*\*", line.strip()) and cur:
            out.append("\n".join(cur).strip()); cur = []
        cur.append(line)
    out.append("\n".join(cur).strip())
    return [s for s in out if s]

def messages(text):
    if len(text.strip()) <= LIMIT: return [text.strip()]
    out, cur = [], ""
    for s in sections(text):
        add = cur + "\n\n" + s if cur else s
        if len(add) <= LIMIT: cur = add; continue
        # A whole section to the next message, unless this one would be left short (the intro alone).
        if len(s) <= LIMIT and len(cur) >= 600: out.append(cur); cur = s; continue
        # Else it fills this one and goes on in the next, between its lines.
        lines = s.split("\n"); head = lines[0].strip(); sep = "\n\n"
        for line in lines:
            add = cur + sep + line if cur else line
            if len(add) > LIMIT and cur:
                out.append(cur); cur = head + " (continued)\n" + line
            else: cur = add
            sep = "\n"
    out.append(cur)
    if any(len(m) > LIMIT for m in out): sys.exit("a single line is longer than a Discord message")
    return out

if __name__ == "__main__":
    notes = sys.argv[1]; d = os.path.dirname(notes)
    for f in os.listdir(d):
        if re.fullmatch(r"discord(-\d+)?\.txt", f): os.remove(os.path.join(d, f))
    ms = messages(open(notes, encoding="utf-8").read())
    names = ["discord.txt"] if len(ms) == 1 else [f"discord-{i}.txt" for i in range(1, len(ms) + 1)]
    for n, m in zip(names, ms):
        open(os.path.join(d, n), "w", encoding="utf-8").write(m + "\n")
        print(f"{os.path.join(d, n)}  {len(m)} characters")
    if len(ms) > 1: print(f"Post these {len(ms)} in order.")
