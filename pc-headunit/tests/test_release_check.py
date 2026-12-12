"""Offline tests for the ID.6 release check (02 R9, 06 R7(b)): emulator id6 profile, car data echo, log analyzer.

    python -m pytest pc-headunit/tests/test_release_check.py
"""
from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import carlife_hu as C                                           # noqa: E402
import release_check as R                                        # noqa: E402
from test_carlife_hu import FakeBridge, MD_INFO_BODY, start_hu  # noqa: E402


def test_id6_profile_and_car_data_args():
    a = C.parse_args(["--hu", "id6"])
    assert a.size == (800, 480)
    assert a.car_data == C.ID6_CAR_DATA and len(a.car_data) == 2 and all(q == 500 for _, _, q in a.car_data)
    assert C.parse_args(["--hu", "honda"]).car_data == []
    assert C.parse_args(["--hu", "id6", "--car-data", "none"]).car_data == []
    assert C.parse_args(["--car-data", "3/1/500,7/0/1000"]).car_data == [(3, 1, 500), (7, 0, 1000)]
    f = C.pb_parse(C.build_hu_info("id6")[8:])
    assert C.pb_get_str(f, 13) == "VW BT 5075" and C.pb_get_str(f, 14) == "VW BT 5075"
    assert C.pb_get_str(C.pb_parse(C.build_statistic_info(C.HU_PROFILES["id6"]["channel"])[8:]), 4) == "20082128"


def test_car_data_rsp_layout_matches_bridge_parser():
    """CarLifeSession.onCarDataOffer: PbReader.all(list, 2) -> {1 moduleID, 2 flag, 3 frequency}."""
    body = C.build_car_data_rsp([(1, 0, 500), (2, 1, 500)])[8:]
    f = C.pb_parse(body)
    entries = [v for n, _, v in f if n == 2]
    assert C.pb_get_int(f, 1) == 2 and len(entries) == 2
    e = C.pb_parse(entries[1])
    assert (C.pb_get_int(e, 1), C.pb_get_int(e, 2), C.pb_get_int(e, 3)) == (2, 1, 500)


def _session(starts: list[bytes], car_speed=None):
    mods = [(1, 0, 500), (2, 0, 500)]
    hu, t, res, out = start_hu(1.5, no_auth=True, hu="id6", size=(800, 480), car_data=mods, car_speed=car_speed)
    b = FakeBridge(hu.port)
    b.send_cmd(C.MD_INFO, MD_INFO_BODY)
    b.send_cmd(C.CAR_DATA_SUBSCRIBE)
    b.pump(lambda m: C.CAR_DATA_SUBSCRIBE_RSP in [x[1] for x in m])
    rsp = [x[2] for x in b.msgs if x[1] == C.CAR_DATA_SUBSCRIBE_RSP][0]
    entries = [v for n, _, v in C.pb_parse(rsp) if n == 2]
    for body in starts or entries:
        b.send_cmd(C.CAR_DATA_START, body)
    if car_speed is not None:
        b.pump(lambda m: C.CAR_VELOCITY in [x[1] for x in m], timeout=3)
    t.join(10)
    b.s.close()
    return res, out, b


def test_loopback_bridge_echoes_each_module():
    res, out, b = _session([], car_speed=42)
    assert res["car_data_ok"] and res["car_data_starts"] == 2
    vel = [x[2] for x in b.msgs if x[1] == C.CAR_VELOCITY]
    assert vel and C.pb_get_int(C.pb_parse(vel[0]), 1) == 42
    assert "car data: OK" in (out / "carlife_hu.log").read_text(encoding="utf-8")


def test_loopback_whole_list_in_one_start_is_mismatch():
    """13.11: CAR_DATA_START всем списком ID.6 проигнорировала - проверка должна это поймать."""
    res, out, _ = _session([C.build_car_data_rsp([(1, 0, 500), (2, 0, 500)])[8:]])
    assert not res["car_data_ok"]
    assert "car data: MISMATCH" in (out / "carlife_hu.log").read_text(encoding="utf-8")


HU_OK = """\
10:00:00.000 video size from INIT_DONE: 1280x688 (the HU asked 800x480)
10:02:00.000 car data: OK, CAR_DATA_START x2, one per module, echoed as offered
10:02:00.000 ==== SUMMARY ====
10:02:00.000 stop reason: duration elapsed
10:02:00.000 video: 3000 frames, 9000000 B, avg 25.0 fps, max gap 1.20 s
"""
PHONE_OK = """\
данные машины: ГУ предлагает moduleID/flag/частота = [1/0/500, 2/0/500]
-> ГУ: CAR_DATA_START по модулю (2) - жду CAR_VELOCITY / CAR_GPS
СБОИ ВИДЕО (стенд): drop=60 delay=0 мс
BRIDGE декодер потерял кадр: жду новый IDR от AA (потерь за сессию: 1)
WL video thermal batteryC=35.0 status=NONE headroom=0.40 transcode=true level=NORMAL cause=- t=1000
"""


def test_analyzer_pass_and_fail():
    res = R.check(HU_OK, PHONE_OK)
    assert all(ok for _, ok, _ in res)
    assert ("mode", True, "video path at session start: transcode") in res
    bad_hu = HU_OK.replace("1280x688", "800x480").replace("max gap 1.20", "max gap 9.00").replace(
        "duration elapsed", "bridge closed the connection").replace("car data: OK", "car data: MISMATCH")
    failed = {n for n, ok, _ in R.check(bad_hu, PHONE_OK.replace("потерял кадр", "-"))}
    got = {n for n, ok, _ in R.check(bad_hu, PHONE_OK.replace("потерял кадр", "-")) if not ok}
    assert got == {"size", "gap", "cardata", "faults", "end"} and failed >= got
    assert {n for n, ok, _ in R.check(HU_OK, "") if not ok} == {"phone"}


def test_analyzer_main_reads_out_dir(tmp_path):
    (tmp_path / "carlife_hu.log").write_text(HU_OK, encoding="utf-8")
    (tmp_path / "headswap-2026-12-12.log").write_text(PHONE_OK, encoding="utf-8")
    assert R.main([str(tmp_path)]) == 0
    (tmp_path / "carlife_hu.log").write_text(HU_OK.replace("1280x688", "1280x720"), encoding="utf-8")
    assert R.main([str(tmp_path)]) == 1


def test_requested_faults_not_applied_fail():
    """Release вместо smoke или непрочитанный файл: строки стенда нет - faults FAIL, а не PASS."""
    no_faults = "\n".join(l for l in PHONE_OK.splitlines() if "СБОИ ВИДЕО" not in l)
    res = {n: ok for n, ok, _ in R.check(HU_OK, no_faults, expect_drop=60)}
    assert res["faults"] is False
    other = {n: ok for n, ok, _ in R.check(HU_OK, PHONE_OK.replace("drop=60", "drop=30"), expect_drop=60)}
    assert other["faults"] is False
    assert {n: ok for n, ok, _ in R.check(HU_OK, PHONE_OK, expect_drop=60)}["faults"] is True
    assert {n: ok for n, ok, _ in R.check(HU_OK, no_faults)}["faults"] is True      # ничего не заказано


def test_main_expect_drop(tmp_path):
    (tmp_path / "carlife_hu.log").write_text(HU_OK, encoding="utf-8")
    (tmp_path / "headswap-2026-12-12.log").write_text(PHONE_OK.replace("СБОИ ВИДЕО", "-"), encoding="utf-8")
    assert R.main([str(tmp_path)]) == 0
    assert R.main([str(tmp_path), "--expect-drop", "60"]) == 1
