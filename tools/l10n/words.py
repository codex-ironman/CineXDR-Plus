#!/usr/bin/env python3
"""Adds or changes phrases in every language, and drops those no longer said.
  words.py todo              what each language lacks (needs the keys: KEYS=/tmp/keys.json ./gradlew :shared:jvmTest --tests '*LangTest*')
  words.py add new.json      {"English phrase": {"zh": "...", "ms": "...", ...}, ...}; every language must be there
"""
import json, sys, glob, os
D = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../../shared/src/commonMain/composeResources/files/lang/')
L = {os.path.basename(f)[:-5]: json.load(open(f)) for f in sorted(glob.glob(D + '*.json'))}
def save():
    for c, d in L.items(): json.dump(dict(sorted(d.items())), open(D + c + '.json', 'w'), ensure_ascii=False, indent=0)
if sys.argv[1] == 'add':
    new = json.load(open(sys.argv[2]))
    for k, v in new.items():
        lack = set(L) - set(v)
        if lack: sys.exit(f'"{k}" lacks {sorted(lack)}')
        for c in L: L[c][k] = v[c]
    save()
elif sys.argv[1] == 'todo':
    keys = set(json.load(open('/tmp/keys.json')))
    for c in L: L[c] = {k: v for k, v in L[c].items() if k in keys}
    save()
    print(json.dumps(sorted(set().union(*[keys - set(d) for d in L.values()])), ensure_ascii=False, indent=1))
