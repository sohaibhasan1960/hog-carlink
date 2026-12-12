"""Release check of a stand run (02 R9, 06 R7(b)): reads the emulator log and the phone log of one
`release_check.ps1` / `stand.ps1 -Hu id6` run and says PASS or FAIL per check. Offline, standard library only.

    python release_check.py <stand out dir> [--max-gap 5] [--min-fps 5] [--expect-size 1280x688]

Checks (ID6_HD mode on the VW ID.6 profile):
  size     the bridge answered INIT_DONE with the ID6_HD size (default 1280x688) to the HU's 800x480
  video    frames arrived, average fps >= --min-fps
  gap      the longest pause between pictures <= --max-gap s (with injected faults: the bridge recovered)
  cardata  one CAR_DATA_START per module offered in CAR_DATA_SUBSCRIBE_RSP, echoed as offered (ADR 0010)
  phone    the phone log shows the offer line and the per-module CAR_DATA_START line
  faults   with --expect-drop/--expect-delay: the phone log shows `СБОИ ВИДЕО (стенд)` with the same numbers (else FAIL:
           release build or unread fault file) and, for drops, decoder losses; without them: informational
  end      the emulator stopped on its duration, not on EOF / write error
  mode     (information) transcode or passthrough, from the phone's per-minute thermal line
Exit code 0 = all PASS.
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

HU_LOG = "carlife_hu.log"


def read(p: Path | None) -> str:
    if p is None or not p.is_file():
        return ""
    return p.read_text(encoding="utf-8", errors="replace")


def phone_log(out: Path) -> Path | None:
    logs = sorted(p for p in out.glob("*.log") if p.name != HU_LOG)
    return logs[-1] if logs else None


def check(hu: str, phone: str, expect_size: str = "1280x688", max_gap: float = 5.0,
          min_fps: float = 5.0, expect_drop: int = 0, expect_delay: int = 0) -> list[tuple[str, bool, str]]:
    res: list[tuple[str, bool, str]] = []

    m = re.search(r"video size from INIT_DONE: (\d+x\d+)", hu)
    res.append(("size", bool(m) and m.group(1) == expect_size,
                f"INIT_DONE {m.group(1) if m else 'not seen'}, want {expect_size}"))

    m = re.findall(r"video: (\d+) frames, \d+ B, avg ([\d.]+) fps(?:, max gap ([\d.]+) s)?", hu)
    frames, fps, gap = (int(m[-1][0]), float(m[-1][1]), float(m[-1][2]) if m[-1][2] else None) if m else (0, 0.0, None)
    res.append(("video", frames > 0 and fps >= min_fps, f"{frames} frames, avg {fps:.1f} fps (min {min_fps})"))
    res.append(("gap", gap is not None and gap <= max_gap,
                f"max gap {'n/a' if gap is None else f'{gap:.2f}'} s (max {max_gap})"))

    m = re.findall(r"car data: (.*)", hu)
    last = m[-1] if m else "no car data line"
    res.append(("cardata", last.startswith("OK"), last))

    offer = re.search(r"ГУ предлагает moduleID/flag/частота = \[([^\]]*)\]", phone)
    start = re.search(r"CAR_DATA_START по модулю \((\d+)\)", phone)
    res.append(("phone", bool(offer and start),
                f"offer [{offer.group(1) if offer else '-'}], CAR_DATA_START x{start.group(1) if start else '-'}"
                if phone else "phone log missing"))

    modes = re.findall(r"WL video thermal .*?transcode=(true|false)", phone)
    mode = {"true": "transcode", "false": "passthrough"}.get(modes[0] if modes else "", "unknown")
    res.append(("mode", True, f"video path at session start: {mode}"))

    faults = re.findall(r"СБОИ ВИДЕО \(стенд\): drop=(\d+) delay=(\d+)", phone)
    active = [f for f in faults if f != ("0", "0")]
    losses = len(re.findall(r"BRIDGE декодер потерял кадр|свой IDR: декодер опорных картинок потерял кадр", phone))
    want = (str(expect_drop), str(expect_delay))
    if expect_drop or expect_delay:
        # сбои заказаны: без строки стенда с теми же числами (release вместо smoke, файл не прочитан) - FAIL, не PASS
        applied = want in active
        need_losses = expect_drop > 0
        ok = applied and (losses > 0 or not need_losses)
        why = (f"requested drop={expect_drop} delay={expect_delay}; "
               + (f"applied, losses seen {losses}" if applied else
                  f"NOT applied (phone log shows {active[-1] if active else 'no fault line'}: smoke build? fault file read?)"))
        res.append(("faults", ok, why))
    elif active:
        res.append(("faults", losses > 0, f"injected drop={active[-1][0]} delay={active[-1][1]}, losses seen {losses}"))
    else:
        res.append(("faults", True, "no faults requested or injected"))

    m = re.findall(r"stop reason: (.*)", hu)
    reason = m[-1] if m else "no summary"
    res.append(("end", reason.startswith("duration elapsed"), f"stop reason: {reason}"))
    return res


def main(argv=None) -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("out", type=Path, help="stand output dir (carlife_hu.log + the pulled phone log)")
    p.add_argument("--max-gap", type=float, default=5.0)
    p.add_argument("--min-fps", type=float, default=5.0)
    p.add_argument("--expect-size", default="1280x688")
    p.add_argument("--expect-drop", type=int, default=0, help="faults requested by release_check.ps1: must be applied")
    p.add_argument("--expect-delay", type=int, default=0)
    a = p.parse_args(argv)
    res = check(read(a.out / HU_LOG), read(phone_log(a.out)), a.expect_size, a.max_gap, a.min_fps,
                a.expect_drop, a.expect_delay)
    for name, ok, why in res:
        print(f"{'PASS' if ok else 'FAIL'} {name:8} {why}")
    ok = all(r[1] for r in res)
    print("RELEASE CHECK: " + ("PASS" if ok else "FAIL"))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
