#!/usr/bin/env python3
"""Mini Party CSV -> report figures.

Usage:
  python tools/plot.py logs/client-a.csv [logs/client-b.csv ...] [--label udp,tcp] [--out reports/figures]

Draws, for every input file on the same axes:
  rtt.png         smoothed RTT (ms) with rttvar band
  loss.png        inbound / outbound loss (%)
  bandwidth.png   bytes in / out per second
  correction.png  reconciliation correction (px) over time
  pred_box.png    box plot of pred_err_px per file
and prints median / p95 for key columns (report these, never the mean).
"""
import argparse, csv, os, statistics, sys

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


def main():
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
