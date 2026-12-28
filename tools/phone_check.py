#!/usr/bin/env python3
"""The Local API checked on a real phone over USB: start a render, follow it, find it again, time it with and without joined LoRAs.

    python tools/phone_check.py info                                    what answers, the models, the LoRAs
    python tools/phone_check.py render --model ID [--loras "a.safetensors@0.8, b.safetensors@0.5"] [--steps 8] [--size 1024x1024]
    python tools/phone_check.py flow   --flow comfy --set "Load Checkpoint.ckpt_name=ID" --set "KSampler.steps=8"   a ready-made flow, run as the canvas runs it
    python tools/phone_check.py join   --model ID --loras "a@0.8, b@0.5, c@0.3, d@0.4"     the same picture joined and not, timed and compared
    python tools/phone_check.py lost   --model ID                       a client that gives up, and finds its picture
    python tools/phone_check.py cancel --model ID                       a render stopped half way
    python tools/phone_check.py loras  --model ID --query "pixel art"   an online search; add --download N to fetch the Nth hit
    python tools/phone_check.py log [RUN]                               a run's own log (the newest without RUN)

Only Python's own library. Pictures and logs go to build/phone-check/. It talks to the DEBUG build (com.abrah.nightmare.api.debug,
port 8822) and reads that build's token through adb; for another build give --pkg, --port and --token. The API has to be on:
Settings, Advanced, API, Listen on the local network. It deletes nothing on the phone but the switch file `join` puts there.
"""
import argparse, json, math, os, re, shutil, struct, subprocess, sys, time, urllib.error, urllib.request, zlib

HERE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(HERE, "build", "phone-check")
HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # never through a system proxy
ARGS = None


def adb_path():
    sdk = [os.environ.get("ANDROID_HOME"), os.environ.get("ANDROID_SDK_ROOT")]
    if os.environ.get("LOCALAPPDATA"):
        sdk.append(os.path.join(os.environ["LOCALAPPDATA"], "Android", "Sdk"))
    for d in filter(None, sdk):
        for name in ("adb.exe", "adb"):
            p = os.path.join(d, "platform-tools", name)
            if os.path.isfile(p):
                return p
    return shutil.which("adb") or sys.exit("adb was not found: install the SDK's platform-tools, or set ANDROID_HOME")


def adb(*a, check=True):
    cmd = [adb_path()] + (["-s", ARGS.serial] if ARGS.serial else []) + list(a)
    r = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and r.returncode:
        sys.exit("adb %s: %s" % (" ".join(a), (r.stderr or r.stdout).strip()))
    return r.stdout.strip()


def token():
    if ARGS.token:
        return ARGS.token
    xml = adb("shell", "run-as", ARGS.pkg, "cat", "shared_prefs/nightmare_api.xml", check=False)
    m = re.search(r'name="token">([^<]+)<', xml)
    return m.group(1) if m else sys.exit("no token yet: open the app, Settings, Advanced, API, switch it on (or give --token)")


def call(method, path, body=None, timeout=330):
    """(status, answer): the JSON where it is JSON, else the bytes. A client that gives up raises TimeoutError."""
    req = urllib.request.Request("http://127.0.0.1:%d%s" % (ARGS.port, path), method=method,
                                 data=None if body is None else json.dumps(body).encode())
    req.add_header("Authorization", "Bearer " + ARGS.token)
    try:
        with HTTP.open(req, timeout=timeout) as r:
            code, data = r.status, r.read()
    except urllib.error.HTTPError as e:
        code, data = e.code, e.read()
    except urllib.error.URLError as e:
        if isinstance(e.reason, TimeoutError):
            raise e.reason
        sys.exit("the phone does not answer on port %d (%s). Is the API on, and the app open?" % (ARGS.port, e.reason))
    except ConnectionError as e:
        sys.exit("the phone closed the connection (%s): the API is off, or the app has just started. Try again in a moment" % e)
    try:
        return code, json.loads(data)
    except ValueError:
        return code, data


def good(code, answer):
    if code >= 400:
        sys.exit("%d: %s" % (code, json.dumps(answer, ensure_ascii=False) if isinstance(answer, dict) else answer))
    return answer


def request(**more):
    # ⚠ The app answers an unchanged request out of its node cache, in no time and with nothing rendered: hence a new seed
    # each time this script runs, unless --seed says one.
    w, h = ARGS.size.lower().split("x")
    body = {"flow": "txt2img", "model": ARGS.model, "prompt": ARGS.prompt, "seed": ARGS.seed, "width": int(w), "height": int(h)}
    if ARGS.steps:
        body["steps"] = ARGS.steps
    if ARGS.cfg is not None:
        body["cfg"] = ARGS.cfg
    if ARGS.loras:
        body["loras"] = names(ARGS.loras)
    body.update(more)
    return body


def names(loras):
    """`a@0.8` as well as `a.safetensors@0.8`."""
    out = []
    for one in filter(None, (x.strip() for x in loras.split(","))):
        name, _, weight = one.partition("@")
        out.append((name if name.endswith(".safetensors") else name + ".safetensors") + "@" + (weight or "1"))
    return ", ".join(out)


def follow(run):
    """The run to its end: (its record, seconds until the first step was seen)."""
    t0, first, shown = time.time(), None, None
    while True:
        s = good(*call("GET", "/runs/%s?wait=%d" % (run, 2 if first is None else 15)))
        if s.get("step") and first is None:
            first = time.time() - t0
        # The API says how long a step takes from the second one on; until then there is nothing to print, and 0 would read as "done soon".
        pace = ", %.1f s a step, %.0f s left" % (s["step_ms"] / 1000, s["eta_ms"] / 1000) if s.get("step_ms") else ""
        line = "  %5.0f s  %-9s %s" % (time.time() - t0, s["state"], "step %s of %s%s" % (s["step"], s["total"], pace) if s.get("total") else s.get("stage", ""))
        if line[9:] != shown:
            print(line, flush=True)
            shown = line[9:]
        if "next" not in s:
            return s, first


KEEP = re.compile(r"running: |joined|join|slow|LoRA|streamed|CPU|released|warn|fail|error", re.I)


def render(tag, **more):
    """One picture, started without waiting: prints what matters, saves the picture and the log."""
    code, s = call("POST", "/run", request(wait=0, **more))
    return finish(tag, code, s, ", seed %d" % more.get("seed", ARGS.seed))


def finish(tag, code, s, about):
    if code == 409 and s.get("run"):
        sys.exit("409: %s" % s["error"])
    run = good(code, s)["run"]
    print("%s: run %s%s, answered %d at once" % (tag, run, about, code))
    s, first = follow(run)
    log = good(*call("GET", "/runs/%s?log=1" % run)).get("log", [])
    os.makedirs(OUT, exist_ok=True)
    with open(os.path.join(OUT, tag + ".log.json"), "w", encoding="utf-8") as f:
        json.dump(dict(s, log=log), f, ensure_ascii=False, indent=1)
    for x in log:
        if KEEP.search(x):
            print("    | " + x)
    for w in s.get("warnings", []):
        print("    ! " + w)
    if s["state"] != "done":
        sys.exit("it ended as %s: %s" % (s["state"], s.get("error")))
    files = []
    for r in s["results"]:
        data = good(*call("GET", r["url"]))
        p = os.path.join(OUT, tag + os.path.splitext(r["url"])[1])
        with open(p, "wb") as f:
            f.write(data)
        files.append(p)
        print("    saved %s (%sx%s)" % (p, r.get("w"), r.get("h")))
    total = s["elapsed_ms"] / 1000
    print("    %.0f s in all, %.0f s until the first step was seen" % (total, first or 0))
    return dict(total=total, first=first or 0, files=files, record=s, log=log)


def pixels(path):
    """An 8-bit PNG's rows, every 4th pixel of every 4th row (enough to compare two pictures)."""
    d = open(path, "rb").read()
    at, idat = 8, b""
    while at < len(d):
        n, kind = struct.unpack(">I4s", d[at:at + 8])
        if kind == b"IHDR":
            w, h, depth, color = struct.unpack(">IIBB", d[at + 8:at + 18])
        if kind == b"IDAT":
            idat += d[at + 8:at + 8 + n]
        at += n + 12
    if depth != 8 or color not in (2, 6):
        return None
    ch = 3 if color == 2 else 4
    raw, row, prev, out = zlib.decompress(idat), w * ch, bytearray(w * ch), []
    for y in range(h):
        f, line = raw[y * (row + 1)], bytearray(raw[y * (row + 1) + 1:(y + 1) * (row + 1)])
        for i in range(row):
            a, b, c = line[i - ch] if i >= ch else 0, prev[i], prev[i - ch] if i >= ch else 0
            if f == 1: line[i] = (line[i] + a) & 255
            elif f == 2: line[i] = (line[i] + b) & 255
            elif f == 3: line[i] = (line[i] + (a + b) // 2) & 255
            elif f == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[i] = (line[i] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        prev = line
        if y % 4 == 0:
            for x in range(0, w, 4):
                out += line[x * ch:x * ch + 3]
    return out


def psnr(one, two):
    a, b = pixels(one), pixels(two)
    if not a or not b or len(a) != len(b):
        return None
    e = sum((x - y) ** 2 for x, y in zip(a, b)) / len(a)
    return math.inf if e == 0 else 10 * math.log10(255 * 255 / e)


def do_info():
    print("info  ", json.dumps(good(*call("GET", "/info", timeout=30))))
    for m in good(*call("GET", "/models"))["models"]:
        print("model  %-28s %-9s %-10s LoRAs: %s" % (m["id"], m["family"], m["native"], m["lora_base"] if m["takes_loras"] else "no"))
    for x in good(*call("GET", "/loras"))["loras"]:
        print("lora   %-44s %-14s %s" % (x["name"], x.get("base") or "?", (x.get("trigger") or "")[:60]))


def do_render():
    render(ARGS.tag)


def do_flow():
    """A flow as it is, with the settings named: a flow of ComfyUI's nodes has none of the request's own (model, steps…)."""
    params = {}
    for one in ARGS.set:
        where, _, value = one.partition("=")
        node, _, name = where.rpartition(".")
        params.setdefault(node, {})[name] = value
    code, s = call("POST", "/run", {"flow": ARGS.flow, "params": params, "wait": 0})
    finish(ARGS.tag, code, s, "")


def do_join():
    if len(names(ARGS.loras).split(",")) < 3:
        sys.exit("give at least three LoRAs, four for the case that was slow")
    switch = "/sdcard/Android/data/%s/files/nightmare-no-lora-join.txt" % ARGS.pkg
    got = {}
    try:
        # A picture nobody times first: it loads the model, and the phone is as warm for one as for the other after it.
        render("warm-up", steps=2, seed=ARGS.seed + 1)
        for i, tag in enumerate(("joined", "separate", "joined-again")):
            adb("shell", "rm -f %s" % switch if tag != "separate" else "echo 1 > %s" % switch)
            # ⚠ The same picture three times has to be rendered three times: 0.8, 0.80 and 0.800 are one strength and three cache keys.
            same = [x if "." in x.rpartition("@")[2] else x + ".0" for x in names(ARGS.loras).split(", ")]
            got[tag] = render(tag, loras=", ".join(x + "0" * i for x in same))
            if got[tag]["total"] < 5:
                sys.exit("that came out of the app's cache, not off the NPU: give another --seed")
    finally:
        adb("shell", "rm -f %s" % switch, check=False)
    print("\nseconds in all:  " + ", ".join("%s %.0f" % (k, v["total"]) for k, v in got.items()))
    if not any("join" in x and "into one" in x or "joined before" in x for x in got["joined"]["log"]):
        print("⚠ nothing was joined: read the log lines above (one may be a LoKr, or the model may take them all as they are)")
    d = psnr(got["joined"]["files"][0], got["separate"]["files"][0])
    print("the two pictures: " + ("not compared" if d is None else "%.1f dB apart (30 and up: rounding; under 25: look at both)" % d))


def do_lost():
    try:
        call("POST", "/run", request(), timeout=6)
        sys.exit("it was done within 6 s: take a bigger picture or more steps")
    except TimeoutError:
        print("the old call, given up after 6 s")
    s = good(*call("GET", "/runs/last"))
    print("GET /runs/last: run %s, %s, \"%s\"" % (s["run"], s["state"], s.get("prompt")))
    code, again = call("POST", "/run", request())
    print("the same request again: %d, it names run %s" % (code, again.get("run")))
    ok = code == 409 and again.get("run") == s["run"]
    s, _ = follow(s["run"])
    print("OK" if ok and s["state"] == "done" and s["results"] else "NOT as it should be: " + json.dumps(s, ensure_ascii=False))


def do_cancel():
    run = good(*call("POST", "/run", request(wait=0, steps=max(ARGS.steps or 0, 30))))["run"]
    while not good(*call("GET", "/runs/%s?wait=2" % run)).get("step"):
        pass
    t = time.time()
    print("cancel:", json.dumps(good(*call("POST", "/cancel"))))
    s, _ = follow(run)
    print("%s after %.1f s: %s" % (s["state"], time.time() - t, "OK" if s["state"] == "cancelled" else "NOT as it should be"))


def do_loras():
    hits = good(*call("POST", "/tools/search_loras", {"query": ARGS.query, "model": ARGS.model})).get("hits", [])
    for i, h in enumerate(hits):
        v = h["versions"][0] if h.get("versions") else {}
        print("%2d  %s %s  %s  %s MB  %s" % (i, h["source"], h["id"], h["name"], v.get("mb"), v.get("trigger") or ""))
    if ARGS.download is None:
        return
    h = hits[ARGS.download]
    s = good(*call("POST", "/tools/download_lora", {"source": h["source"], "id": h["id"], "version": h["versions"][0]["id"], "model": ARGS.model, "wait": 0}))
    print("download %s started (one of 512 MB or more asks on the phone first)" % s["run"])
    while "next" in s:
        s = good(*call("GET", "/runs/%s?wait=5" % s["run"]))
        print("  %s %s of %s MB" % (s["state"], s.get("done_bytes", 0) // 10**6, s.get("total_bytes", 0) // 10**6), flush=True)
    print(json.dumps(s.get("result") or s.get("error"), ensure_ascii=False))


def do_log():
    s = good(*call("GET", "/runs/%s?log=1" % (ARGS.query or "last")))
    print(json.dumps(s, ensure_ascii=False, indent=1))


def main():
    global ARGS
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("what", choices=["info", "render", "flow", "join", "lost", "cancel", "loras", "log"])
    p.add_argument("query", nargs="?", help=argparse.SUPPRESS)
    p.add_argument("--query", dest="q")
    p.add_argument("--model"); p.add_argument("--loras", default=""); p.add_argument("--steps", type=int); p.add_argument("--cfg", type=float)
    p.add_argument("--size", default="1024x1024"); p.add_argument("--seed", type=int, default=int(time.time()) % 10**8)
    p.add_argument("--prompt", default="a red fox in the snow, detailed fur, morning light")
    p.add_argument("--tag", default="render", help="the saved files' name")
    p.add_argument("--download", type=int)
    p.add_argument("--flow", default="comfy", help="for `flow`: an id of GET /flows")
    p.add_argument("--set", action="append", default=[], metavar="NODE.SETTING=VALUE", help="for `flow`: one setting of one node")
    p.add_argument("--pkg", default="com.abrah.nightmare.api.debug"); p.add_argument("--port", type=int, default=8822)
    p.add_argument("--token", default=os.environ.get("NM_TOKEN")); p.add_argument("--serial")
    p.add_argument("--no-adb", action="store_true", help="the port is forwarded already, and --token is given")
    ARGS = p.parse_args()
    ARGS.query = ARGS.q or ARGS.query
    if ARGS.what in ("render", "join", "lost", "cancel", "loras") and not ARGS.model:
        sys.exit("give --model: `info` lists them")
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if not ARGS.no_adb:
        adb("forward", "tcp:%d" % ARGS.port, "tcp:%d" % ARGS.port)
    ARGS.token = token()
    globals()["do_" + ARGS.what]()


if __name__ == "__main__":
    main()
