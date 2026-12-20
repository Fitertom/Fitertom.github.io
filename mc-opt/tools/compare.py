#!/usr/bin/env python3
"""Compare two harness runs.

    compare.py <runA> <runB>          (run names under $MCENV/runs, or paths)

Exit code 0 = identical, 1 = divergence. On divergence prints the first tick
where anything differs, every differing key at that tick, and a ready-made
command to re-run both sides with full text dumps at that tick.
"""
import difflib
import os
import signal
import sys

signal.signal(signal.SIGPIPE, signal.SIG_DFL)
from collections import defaultdict

MCENV = os.environ.get("MCENV", "/home/user/mcenv")


def resolve(r):
    return r if os.path.isdir(r) else os.path.join(MCENV, "runs", r)


def load(run):
    data = defaultdict(dict)  # tick -> {(dim,key): hash}
    with open(os.path.join(resolve(run), "out", "hashes.tsv")) as f:
        for line in f:
            tick, dim, key, h = line.rstrip("\n").split("\t")
            data[int(tick)][(int(dim), key)] = h
    return data


def show_dump_diff(a_name, b_name, t, diff, max_lines=60):
    """If both runs wrote text dumps for tick t, print a unified diff per differing key."""
    for dim, key in diff[:5]:
        fname = key.replace(":", "_") + ".txt"
        pa = os.path.join(resolve(a_name), "out", "dump", f"t{t}", f"d{dim}", fname)
        pb = os.path.join(resolve(b_name), "out", "dump", f"t{t}", f"d{dim}", fname)
        if not (os.path.exists(pa) and os.path.exists(pb)):
            continue
        with open(pa) as fa, open(pb) as fb:
            lines = list(difflib.unified_diff(fa.readlines(), fb.readlines(),
                                              f"A/{dim}/{key}", f"B/{dim}/{key}", n=2))
        print(f"\n--- field diff dim {dim} {key} ({len(lines)} lines) ---")
        sys.stdout.writelines(lines[:max_lines])
        if len(lines) > max_lines:
            print(f"... {len(lines) - max_lines} more lines")


def main():
    a_name, b_name = sys.argv[1], sys.argv[2]
    a, b = load(a_name), load(b_name)
    ticks = sorted(set(a) | set(b))
    for t in ticks:
        if t not in a or t not in b:
            print(f"tick {t}: present only in {'A' if t in a else 'B'} (run lengths differ)")
            return 1
        ka, kb = a[t], b[t]
        diff = sorted(k for k in set(ka) | set(kb) if ka.get(k) != kb.get(k))
        if diff:
            print(f"DIVERGENCE at tick {t}: {len(diff)} of {len(set(ka) | set(kb))} records differ")
            for dim, key in diff[:40]:
                print(f"  dim {dim:>3}  {key:<28} A={ka.get((dim, key), '<missing>')}  B={kb.get((dim, key), '<missing>')}")
            if len(diff) > 40:
                print(f"  ... {len(diff) - 40} more")
            show_dump_diff(a_name, b_name, t, diff)
            prev = max([x for x in ticks if x < t], default=0)
            print(f"\nlast identical checkpoint: tick {prev}")
            print(f"re-run both with DUMP_TICKS={t} (and EVERY=1 to narrow to the exact tick), then diff "
                  f"$MCENV/runs/<run>/out/dump/t{t}/")
            return 1
    n = sum(len(v) for v in a.values())
    print(f"IDENTICAL: {len(ticks)} checkpoints, {n} records, last tick {ticks[-1]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
