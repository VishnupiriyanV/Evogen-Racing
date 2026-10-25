#!/usr/bin/env python3
"""Evogen Racing CSV -> report figures.

Usage:
  python3 tools/plot.py logs/client-a.csv [logs/client-b.csv ...] [--label udp,tcp] [--out reports/figures]
  python3 tools/plot.py reports/experiments/<date>        # directory mode (tools/experiments.sh output)

Directory mode reads <preset>_<mode>_r<k>[_<tag>...]_rep<n>_bot<i>.csv, keeps the RACE rows, and per
repetition averages over the bots: median rtt_ms, median bytes_in_s, p95 pred_err_px and the % of rows
with extrapolating > 0. It writes experiment_r<k>.png per redundancy value (x = preset, bars = snapshot
mode [+ tags], error bars = stdev over repetitions) and summary.csv next to the CSVs.

Draws, for every input file on the same axes:
  rtt.png         smoothed RTT (ms) with rttvar band
  loss.png        inbound / outbound loss (%)
  bandwidth.png   bytes in / out per second
  correction.png  reconciliation correction (px) over time
  pred_box.png    box plot of pred_err_px per file
and prints median / p95 for key columns (report these, never the mean).
"""
import argparse, csv, os, re, statistics, sys
from collections import defaultdict

import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt


def load(path):
    cols = {}
    with open(path, newline="") as f:
        for row in csv.DictReader(f):
            for k, v in row.items():
                if k is None:
                    continue
                k = k.strip()
                try:
                    val = float(v) if v not in ("", None) else None
                except ValueError:
                    val = v
                cols.setdefault(k, []).append(val)
    return cols


def nums(col):
    return [v for v in col if isinstance(v, float)]


def pct(values, p):
    if not values:
        return float("nan")
    s = sorted(values)
    i = min(len(s) - 1, max(0, int(round(p / 100.0 * (len(s) - 1)))))
    return s[i]


def series(data, key):
    t = data.get("t_ms", [])
    y = data.get(key, [])
    pts = [(a / 1000.0, b) for a, b in zip(t, y) if isinstance(a, float) and isinstance(b, float)]
    return [p[0] for p in pts], [p[1] for p in pts]


PRESET_ORDER = ["perfect", "lan", "wifi", "bad"]
NAME_RE = re.compile(r"^(?P<preset>[a-z0-9]+)_(?P<mode>[a-z]+)_r(?P<red>\d+)(?P<tags>(?:_[A-Za-z0-9.+-]+?)*)_rep(?P<rep>\d+)_bot(?P<bot>\d+)\.csv$")
# (summary column, figure title, y label, function of one bot's race rows)
METRICS = [
    ("rtt_ms_median", "RTT (median)", "ms", lambda d: med(nums(d.get("rtt_ms", [])))),
    ("bytes_in_s_median", "Download (median)", "bytes/s", lambda d: med(nums(d.get("bytes_in_s", [])))),
    ("pred_err_px_p95", "Prediction correction (p95)", "px", lambda d: pct(nums(d.get("pred_err_px", [])), 95)),
    ("extrapolating_pct", "Rows extrapolating", "% of ticks",
     lambda d: 100.0 * sum(1 for v in nums(d.get("extrapolating", [])) if v > 0) / max(1, len(nums(d.get("extrapolating", []))))),
]
EXTRA_SUMMARY = [
    ("snapshot_bytes_median", lambda d: med(nums(d.get("snapshot_bytes", [])))),
    ("bytes_out_s_median", lambda d: med(nums(d.get("bytes_out_s", [])))),
    ("max_corr_px_max", lambda d: max(nums(d.get("max_corr_px", [])) or [float("nan")])),
    ("undecodable_max", lambda d: max(nums(d.get("undecodable", [])) or [float("nan")])),
    ("jump_near_px_mean", lambda d: mean_or_nan(nums(d.get("jump_near_px", [])))),
    ("jump_near_px_p95", lambda d: pct(nums(d.get("jump_near_px", [])), 95)),
    ("jump_far_px_mean", lambda d: mean_or_nan(nums(d.get("jump_far_px", [])))),
    ("jump_far_px_p95", lambda d: pct(nums(d.get("jump_far_px", [])), 95)),
    ("pending_inputs_median", lambda d: med(nums(d.get("pending_inputs", [])))),
    ("interp_delay_ms_mean", lambda d: mean_or_nan(nums(d.get("interp_delay_ms", [])))),
]


def mean_or_nan(values):
    return sum(values) / len(values) if values else float("nan")


def med(values):
    return statistics.median(values) if values else float("nan")


def race_rows(data):
    game = data.get("game", [])
    keep = [i for i, g in enumerate(game) if g == "RACE"]
    return {k: [v[i] for i in keep if i < len(v)] for k, v in data.items()}


def directory_mode(folder, out):
    groups = defaultdict(lambda: defaultdict(list))   # (preset, mode+tags, red) -> rep -> [bot data]
    for name in sorted(os.listdir(folder)):
        m = NAME_RE.match(name)
        if not m:
            continue
        mode = m["mode"] + m["tags"]
        groups[(m["preset"], mode, int(m["red"]))][int(m["rep"])].append(race_rows(load(os.path.join(folder, name))))
    if not groups:
        sys.exit("no experiment CSVs (<preset>_<mode>_r<k>_rep<n>_bot<i>.csv) in " + folder)
    out = out or folder
    os.makedirs(out, exist_ok=True)
    keys = [k for k, _, _, _ in METRICS] + [k for k, _ in EXTRA_SUMMARY]
    fns = [f for _, _, _, f in METRICS] + [f for _, f in EXTRA_SUMMARY]
    summary = {}
    for cond, reps in groups.items():
        per_rep = []
        for rep, bots in sorted(reps.items()):
            vals = []
            for fn in fns:
                v = [fn(b) for b in bots if b.get("game")]
                v = [x for x in v if x == x]
                vals.append(sum(v) / len(v) if v else float("nan"))
            per_rep.append(vals)
        cols = list(zip(*per_rep))
        summary[cond] = [(statistics.mean(c) if all(x == x for x in c) else float("nan"),
                          statistics.stdev(c) if len(c) > 1 and all(x == x for x in c) else 0.0) for c in cols] + [len(per_rep)]
    sp = os.path.join(out, "summary.csv")
    with open(sp, "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["preset", "mode", "redundancy", "reps"] + [h for k in keys for h in (k, k + "_sd")])
        for (preset, mode, red), row in sorted(summary.items(), key=lambda kv: (kv[0][2], order(kv[0][0]), kv[0][1])):
            w.writerow([preset, mode, red, row[-1]] + [("%.3f" % x) for mean_sd in row[:-1] for x in mean_sd])
    print("wrote", sp)
    print("\n%-8s %-14s %3s %4s " % ("preset", "mode", "r", "reps") + " ".join("%18s" % k for k in keys[:5]))
    for (preset, mode, red), row in sorted(summary.items(), key=lambda kv: (kv[0][2], order(kv[0][0]), kv[0][1])):
        print("%-8s %-14s %3d %4d " % (preset, mode, red, row[-1]) + " ".join("%11.2f ±%5.2f" % row[i] for i in range(5)))
    for red in sorted({c[2] for c in summary}):
        conds = [c for c in summary if c[2] == red]
        presets = sorted({c[0] for c in conds}, key=order)
        modes = sorted({c[1] for c in conds})
        fig, axes = plt.subplots(2, 2, figsize=(10, 7))
        width = 0.8 / max(1, len(modes))
        for mi, (key, title, ylabel, _) in enumerate(METRICS):
            ax = axes[mi // 2][mi % 2]
            for j, mode in enumerate(modes):
                xs, ys, es = [], [], []
                for i, preset in enumerate(presets):
                    row = summary.get((preset, mode, red))
                    if row:
                        xs.append(i + (j - (len(modes) - 1) / 2) * width)
                        ys.append(row[mi][0]); es.append(row[mi][1])
                ax.bar(xs, ys, width, yerr=es, capsize=3, label=mode)
            ax.set_xticks(range(len(presets))); ax.set_xticklabels(presets)
            ax.set_title(title); ax.set_ylabel(ylabel); ax.grid(axis="y", alpha=0.3); ax.set_ylim(bottom=0)
        axes[0][0].legend(fontsize=8, title="snapshot mode")
        reps = max(summary[c][-1] for c in conds)
        fig.suptitle("Race rows, input redundancy %d, mean of %d repetition(s), error bars = stdev" % (red, reps))
        fig.tight_layout()
        p = os.path.join(out, "experiment_r%d.png" % red); fig.savefig(p, dpi=150); plt.close(fig); print("wrote", p)


def order(preset):
    if preset in PRESET_ORDER:
        return (PRESET_ORDER.index(preset), 0, "")
    m = re.match(r"^([a-z]+)(\d+)$", preset)          # loss5, loss10 ... in numeric order
    return (len(PRESET_ORDER), int(m.group(2)), m.group(1)) if m else (len(PRESET_ORDER) + 1, 0, preset)


def main():
    if len(sys.argv) >= 2 and os.path.isdir(sys.argv[1]):
        ap = argparse.ArgumentParser()
        ap.add_argument("folder")
        ap.add_argument("--out", default=None)
        a = ap.parse_args()
        directory_mode(a.folder, a.out)
        return
    ap = argparse.ArgumentParser()
    ap.add_argument("files", nargs="+")
    ap.add_argument("--label", default=None, help="comma-separated labels, one per file")
    ap.add_argument("--out", default=os.path.join("reports", "figures"))
    a = ap.parse_args()
    labels = a.label.split(",") if a.label else [os.path.splitext(os.path.basename(f))[0] for f in a.files]
    if len(labels) != len(a.files):
        sys.exit("--label needs one label per file")
    os.makedirs(a.out, exist_ok=True)
    datasets = [(lab, load(f)) for lab, f in zip(labels, a.files)]

    def line_plot(name, keys, ylabel, title):
        plt.figure(figsize=(8, 3.6))
        for lab, d in datasets:
            for key, style in keys:
                x, y = series(d, key)
                if x:
                    plt.plot(x, y, style, linewidth=1.2, label=f"{lab} {key}")
        plt.xlabel("time (s)"); plt.ylabel(ylabel); plt.title(title)
        plt.grid(alpha=0.3); plt.legend(fontsize=7); plt.tight_layout()
        p = os.path.join(a.out, name); plt.savefig(p, dpi=160); plt.close(); print("wrote", p)

    # RTT with rttvar band
    plt.figure(figsize=(8, 3.6))
    for lab, d in datasets:
        x, y = series(d, "rtt_ms"); _, v = series(d, "rttvar_ms")
        if x:
            plt.plot(x, y, linewidth=1.2, label=f"{lab} rtt")
            if len(v) == len(y):
                plt.fill_between(x, [yy - vv for yy, vv in zip(y, v)], [yy + vv for yy, vv in zip(y, v)], alpha=0.15)
    plt.xlabel("time (s)"); plt.ylabel("ms"); plt.title("Smoothed RTT (band = rttvar)")
    plt.grid(alpha=0.3); plt.legend(fontsize=7); plt.tight_layout()
    p = os.path.join(a.out, "rtt.png"); plt.savefig(p, dpi=160); plt.close(); print("wrote", p)

    line_plot("loss.png", [("loss_in_pct", "-"), ("loss_out_pct", "--")], "%", "Packet loss")
    line_plot("bandwidth.png", [("bytes_in_s", "-"), ("bytes_out_s", "--")], "bytes/s", "Bandwidth")
    line_plot("correction.png", [("pred_err_px", "-")], "px", "Reconciliation correction")

    plt.figure(figsize=(6, 3.6))
    box = [nums(d.get("pred_err_px", [])) or [0.0] for _, d in datasets]
    plt.boxplot(box, showfliers=False)
    plt.xticks(range(1, len(labels) + 1), labels)
    plt.ylabel("px"); plt.title("Prediction correction per run"); plt.grid(alpha=0.3); plt.tight_layout()
    p = os.path.join(a.out, "pred_box.png"); plt.savefig(p, dpi=160); plt.close(); print("wrote", p)

    print("\n%-14s %-16s %10s %10s" % ("run", "column", "median", "p95"))
    for lab, d in datasets:
        for key in ("rtt_ms", "jitter_ms", "pred_err_px", "bytes_in_s", "snapshot_bytes"):
            v = nums(d.get(key, []))
            if v:
                print("%-14s %-16s %10.2f %10.2f" % (lab, key, statistics.median(v), pct(v, 95)))


if __name__ == "__main__":
    main()
