#!/usr/bin/env python3
"""Counts v3 test methods per module and category from tests.txt and build/methods-*.tsv."""
import collections, fnmatch, glob, os, re

os.chdir(os.path.dirname(os.path.abspath(__file__)))
ANNOTATION = re.compile(r"^\s*@(Test|ParameterizedTest|RepeatedTest|ObjectSourceParameterizedTest|TestFactory|TestTemplate)\b", re.M)
rules = [[p.strip() for p in line.split("|")] for line in open("tests.txt") if line.count("|") == 2 and line[0] != "#"]
files = [r for r in rules if "#" not in r[0]]
methods = {r[0]: r for r in rules if "#" in r[0]}
runs = collections.defaultdict(collections.Counter)
details = {}
for path in glob.glob("build/methods-*.tsv"):
    for line in open(path):
        status, name, detail = line.rstrip("\n").split("\t")
        runs[name][status] += 1
        if status == "FAILED":
            details.setdefault(name, detail)

KOTEST = re.compile(r"io\.kotest\.core\.spec\.style")
table = collections.defaultdict(collections.Counter)
invocations = collections.defaultdict(collections.Counter)
module_of = {}
for path in glob.glob("v3/*/src/test/**/*.*", recursive=True):
    if not path.endswith((".kt", ".java")):
        continue
    module, name = path.split("/")[1], re.sub(r"^v3/[^/]+/src/test/(java|kotlin)/", "", path)
    text = open(path).read()
    count = len(ANNOTATION.findall(text))
    if KOTEST.search(text):
        module, count = "engine (Kotest, generated names not counted)", len(re.findall(r'^\s*"[^\n]*" \{$', text, re.M))
    rule = next((r for r in files if fnmatch.fnmatch(name, r[0])), None)
    table[module]["methods"] += count
    if rule and rule[1] in ("removed", "internal", "absent"):
        table[module][rule[1]] += count
        continue
    package = os.path.dirname(name).replace("/", ".")
    for owner in re.findall(r"^(?:public |abstract |open )*class (\w+)", text, re.M):
        module_of[f"{package}.{owner}"] = (module, rule)

unexplained, seen = [], collections.Counter()
for name, status in sorted(runs.items()):
    owner = re.split(r"[#$]", name)[0]
    if owner not in module_of:
        continue
    module, rule = module_of[owner]
    for key, n in status.items():
        invocations[module][key] += n
    known = methods.get(name) or methods.get(name.split("#")[0] + "#*")
    if status["FAILED"]:
        category = known[1] if known else "UNEXPLAINED"
        if not known:
            unexplained.append((name, details[name]))
    elif status["SUCCESSFUL"]:
        category = "carried" if rule and rule[1] == "carried" else "passed"
        if known and known[1] in ("difference", "limit", "bug"):
            category = known[1] + " but passed"
    else:
        category = known[1] if known else "disabled in v3"
    table[module][category] += 1
    seen[module] += 1

for module, row in sorted(table.items()):
    counted = sum(v for k, v in row.items() if k != "methods")
    print(module, dict(row), "not run:", row["methods"] - counted, "| runs:", dict(invocations[module]))
for name, detail in unexplained:
    print("UNEXPLAINED", name, detail[:200], sep="\n   ")
