#!/usr/bin/env python3
"""The ComfyUI calls checked on a real phone over USB, with the example workflows of examples/comfyui.

    python tools/comfy_check.py info                       the nodes, models, CLIPs, VAEs and LoRAs a workflow can name
    python tools/comfy_check.py check [NAME ...]           every example (or these) checked against expected.json, nothing rendered
    python tools/comfy_check.py run NAME [NAME ...]        sent, followed over the WebSocket, its pictures, clips or song saved and measured
    python tools/comfy_check.py protocol NAME              upload, queue, delete, interrupt, history, view, with that example as the work
    python tools/comfy_check.py run my_workflow.json       any API-format file of your own

NAME is an example's file name or its number (07). To run one with what is on the phone instead of what it names:
--model ID --clip NAME --vae NAME --lora NAME, or any input with --set 5.steps=4 (node id, input).

Only Python's own library. Pictures go to build/comfy-check/. Like phone_check.py it talks to the DEBUG build (port 8822) and reads
that build's token through adb: --pkg, --port and --token for another one. --base URL is another server altogether, the JVM one of
ComfyDevServer or a ComfyUI on this PC (`--base http://127.0.0.1:8188`), without adb.
"""
import argparse, base64, json, os, re, socket, struct, sys, time, urllib.error, urllib.parse, urllib.request, uuid

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import phone_check as phone  # adb and the token

ROOT = os.path.join(phone.HERE, "examples", "comfyui")
OUT = os.path.join(phone.HERE, "build", "comfy-check")
HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))
ARGS = None
FAILED = []


def say(ok, what, more=""):
    print("  %s %s%s" % ("OK  " if ok else "FAIL", what, "" if ok or not more else ": " + str(more)[:600]), flush=True)
    if not ok:
        FAILED.append(what)
    return ok


def call(method, path, body=None, kind="application/json", timeout=120):
    """(status, answer): the JSON where it is JSON, else the bytes."""
    data = body if body is None or isinstance(body, bytes) else json.dumps(body).encode()
    req = urllib.request.Request(ARGS.base + path, method=method, data=data)
    if data is not None:
        req.add_header("Content-Type", kind)
    try:
        with HTTP.open(req, timeout=timeout) as r:
            code, data = r.status, r.read()
    except urllib.error.HTTPError as e:
        code, data = e.code, e.read()
    except (urllib.error.URLError, ConnectionError) as e:
        sys.exit("no answer (%s). Is the API on, and the app open?" % e)
    try:
        return code, json.loads(data)
    except ValueError:
        return code, data


# ---- the WebSocket, as little of it as this needs -------------------------------------------------------------------------

class Socket:
    def __init__(self, client):
        u = urllib.parse.urlsplit(ARGS.base)
        self.s = socket.create_connection((u.hostname, u.port or 80), timeout=30)
        key = base64.b64encode(os.urandom(16)).decode()
        self.s.sendall(("GET %s/ws?clientId=%s HTTP/1.1\r\nHost: %s\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: %s\r\n"
                        "Sec-WebSocket-Version: 13\r\n\r\n" % (u.path, client, u.netloc, key)).encode())
        self.buf = b""
        while b"\r\n\r\n" not in self.buf:
            self.more()
        head, self.buf = self.buf.split(b"\r\n\r\n", 1)
        if b" 101 " not in head.split(b"\r\n")[0]:
            sys.exit("the WebSocket was refused: " + head.decode(errors="replace").split("\r\n")[0])
        self.s.settimeout(ARGS.patience)

    def more(self):
        d = self.s.recv(65536)
        if not d:
            raise ConnectionError("the WebSocket was closed")
        self.buf += d

    def take(self, n):
        while len(self.buf) < n:
            self.more()
        d, self.buf = self.buf[:n], self.buf[n:]
        return d

    def send(self, op, data):
        mask = os.urandom(4)
        self.s.sendall(bytes([0x80 | op, 0x80 | len(data)]) + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(data)))

    def next(self):
        """The next message: a dict for an event, bytes for a picture."""
        whole, kind = b"", None
        while True:
            a, b = self.take(2)
            n = b & 127
            n = struct.unpack(">H", self.take(2))[0] if n == 126 else struct.unpack(">Q", self.take(8))[0] if n == 127 else n
            data, op = self.take(n), a & 15
            if op == 9:
                self.send(10, data[:125])
            elif op == 8:
                raise ConnectionError("the phone closed the WebSocket")
            elif op < 3:
                kind, whole = kind or op, whole + data
                if a & 0x80:
                    return json.loads(whole) if kind == 1 else whole


# ---- the examples ---------------------------------------------------------------------------------------------------------

def load(name):
    """(short name, workflow, what expected.json says of it)."""
    path = name if os.path.isfile(name) else None
    known = sorted(f for f in os.listdir(ROOT) if f.endswith(".json") and f != "expected.json")
    if not path:
        hit = [f for f in known if f == name or f[:-5] == name or f.startswith(name + "_")]
        path = os.path.join(ROOT, hit[0]) if len(hit) == 1 else sys.exit("no example \"%s\": there are %s" % (name, ", ".join(f[:-5] for f in known)))
    with open(path, encoding="utf-8") as f:
        flow = json.load(f)
    flow = flow.get("prompt", flow)
    short = os.path.splitext(os.path.basename(path))[0]
    with open(os.path.join(ROOT, "expected.json"), encoding="utf-8") as f:
        want = json.load(f).get(short, {"what": path, "expect": "ok"})
    return short, change(flow), want


def change(flow):
    """The workflow with --model, --clip, --vae, --lora and --set put in."""
    if "nodes" in flow:
        return flow
    use = {"UNETLoader": ("unet_name", ARGS.model), "CheckpointLoaderSimple": ("ckpt_name", ARGS.model), "CLIPLoader": ("clip_name", ARGS.clip),
           "VAELoader": ("vae_name", ARGS.vae), "LoraLoader": ("lora_name", ARGS.lora), "LoraLoaderModelOnly": ("lora_name", ARGS.lora)}
    for n in flow.values():
        k, v = use.get(n["class_type"], (None, None))
        if v:
            n["inputs"][k] = v
    for s in ARGS.set or []:
        m = re.match(r"([^.=]+(?::[^.=]+)*)\.([^=]+)=(.*)$", s) or sys.exit("--set wants NODE.INPUT=VALUE, not " + s)
        try:
            v = json.loads(m.group(3))
        except ValueError:
            v = m.group(3)
        (flow.get(m.group(1)) or sys.exit("no node " + m.group(1)))["inputs"][m.group(2)] = v
    return flow


def upload(name):
    with open(os.path.join(ROOT, "input", name), "rb") as f:
        data = f.read()
    b = uuid.uuid4().hex
    part = "--%s\r\nContent-Disposition: form-data; name=\"%s\"%s\r\n\r\n"
    body = (part % (b, "overwrite", "")).encode() + b"true\r\n" + (part % (b, "image", "; filename=\"%s\"\r\nContent-Type: image/png" % name)).encode() + data + ("\r\n--%s--\r\n" % b).encode()
    return call("POST", "/upload/image", body, "multipart/form-data; boundary=" + b)


def inputs(want):
    for i in want.get("inputs", []):
        code, a = upload(i)
        if code != 200:
            sys.exit("the upload of %s was refused: %s" % (i, a))


def missing(answer):
    """What a refusal says is not on the phone (a model, a ControlNet), when that is all that is wrong; else None."""
    errors = [(n["class_type"], e) for n in answer.get("node_errors", {}).values() for e in n["errors"]]
    names = [e.get("extra_info", {}).get("received_value") for c, e in errors if e["type"] == "value_not_in_list" and ("Loader" in c or c == "LoadBackgroundRemovalModel")]
    names += [e["message"] for c, e in errors if "is not on the phone" in e["message"] and e["type"] == "custom_validation_failed"]
    # The samplers on offer are those of the models there are, so one may be missing along with its model.
    rest = [e for c, e in errors if e["type"] == "value_not_in_list" and e.get("extra_info", {}).get("input_name") == "sampler_name"]
    return names if names and len(names) + len(rest) == len(errors) else None


def do_info():
    code, o = call("GET", "/object_info")
    print("%d nodes: %s" % (len(o), ", ".join(sorted(o))))
    for f in ("checkpoints", "diffusion_models", "text_encoders", "vae", "loras", "controlnet", "upscale_models"):
        print("%-17s %s" % (f, ", ".join(call("GET", "/models/" + f)[1]) or "none"))
    print("system           ", json.dumps(call("GET", "/system_stats")[1]))


def do_check():
    absent = 0
    for name in ARGS.names or sorted(f[:-5] for f in os.listdir(ROOT) if f.endswith(".json") and f != "expected.json"):
        short, flow, want = load(name)
        inputs(want)
        code, a = call("POST", "/prompt", {"prompt": flow, "check_only": True})
        text = json.dumps(a, ensure_ascii=False)
        print("%s  %s" % (short, want["what"]))
        lost = missing(a) if code == 400 else None
        said = [x for x in want.get("says" if want["expect"] == "refused" else "notes", []) if x not in (a["error"]["message"] if "error" in a and isinstance(a["error"], dict) else text)]
        if lost and (said or want["expect"] == "ok"):
            absent += 1
            print("  --   not on this phone: %s" % ", ".join(map(str, lost)))
            continue
        say((code == 200) == (want["expect"] == "ok") and not said, "%s, %s" % (short, want["expect"]), "%s: %s %s" % (code, "it does not say %s; " % said if said else "", a.get("error", a)))
        for n in a.get("notes", []):
            print("       note #%s %s: %s" % (n.get("node"), n.get("class_type"), n.get("text")))
        if want["expect"] == "refused":
            print("       " + str(a.get("error", {}).get("message", a)).replace("\n", "\n       ")[:900])
    if absent:
        print("%d examples name models this phone does not have: that is no fault. Give --model, or --lora, --clip, --vae" % absent)


def size(data):
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return list(struct.unpack(">II", data[16:24]))
    # An MP4 says its size at the end of each track's header; a sound track's is 0 x 0.
    for m in re.finditer(b"tkhd", data) if data[4:8] == b"ftyp" else ():
        end = m.start() - 4 + struct.unpack(">I", data[m.start() - 4:m.start()])[0]
        w, h = struct.unpack(">II", data[end - 8:end])
        if w and h:
            return [w >> 16, h >> 16]
    return None


def one(short, flow, want, ws, client):
    code, a = call("POST", "/prompt", {"prompt": flow, "client_id": client})
    if code != 200:
        say(False, short, a.get("error", a) if isinstance(a, dict) else a)
        return None
    pid, t0, shown, seen = a["prompt_id"], time.time(), "", set()
    for n in a.get("notes", []):
        print("       note #%s: %s" % (n.get("node"), n.get("text")))
    while True:
        m = ws.next()
        if isinstance(m, bytes):
            seen.add("picture")
            continue
        d = m.get("data", {})
        if d.get("prompt_id") not in (None, pid):
            continue
        seen.add(m["type"])
        if m["type"] == "progress":
            line = "node %s, step %s of %s" % (d.get("node"), d["value"], d["max"])
            if line != shown:
                print("  %5.0f s  %s" % (time.time() - t0, line), flush=True)
            shown = line
        elif m["type"] in ("execution_error", "execution_interrupted"):
            say(False, short, d.get("exception_message") or m["type"])
        if m["type"] == "executing" and d.get("node") is None and d.get("prompt_id") == pid:
            break
    code, h = call("GET", "/history/" + pid)
    h = h.get(pid, {})
    if h.get("status", {}).get("status_str") != "success":
        return h
    pictures = [i for o in h["outputs"].values() for i in o.get("images", []) + o.get("audio", [])]
    os.makedirs(OUT, exist_ok=True)
    sizes = []
    for i, p in enumerate(pictures):
        code, data = call("GET", "/view?" + urllib.parse.urlencode({k: p[k] for k in ("filename", "subfolder", "type")}))
        path = os.path.join(OUT, short + ("" if i == 0 else "_%d" % (i + 1)) + os.path.splitext(p["filename"])[1])
        with open(path, "wb") as f:
            f.write(data)
        sizes.append(size(data))
        print("       saved %s %s" % (path, sizes[-1]))
    want_size = None if ARGS.model or ARGS.set else want.get("size") or (want["video"][:2] if "video" in want else None)
    say(bool(pictures) and (not want_size or sizes[0] == want_size), "%s, %.0f s" % (short, time.time() - t0), "pictures %s, expected %s" % (sizes, want_size))
    lost = {"execution_start", "executing", "executed", "execution_success"} - seen
    say(not lost, "its events came over the WebSocket", "missing: %s" % lost)
    return h


def do_run():
    client = uuid.uuid4().hex
    ws = Socket(client)
    say(ws.next().get("type") == "status", "the WebSocket opens with a status")
    for name in ARGS.names:
        short, flow, want = load(name)
        print("%s  %s" % (short, want["what"]))
        inputs(want)
        one(short, flow, want, ws, client)


def until(test, s=30):
    end = time.time() + s
    while time.time() < end:
        v = test()
        if v:
            return v
        time.sleep(0.2)
    return None


def do_protocol():
    short, flow, want = load(ARGS.names[0])
    inputs(want)
    code, a = upload("house.png")
    say(code == 200 and a["name"] == "house.png" and a["type"] == "input", "upload", a)
    say(size(call("GET", "/view?filename=house.png&type=input")[1]) == [1024, 1024], "view gives it back")
    sampler = next((k for k, n in flow.items() if n["class_type"] == "KSampler"), None) or sys.exit("take an example with a KSampler")

    def send(seed):
        flow[sampler]["inputs"].update(seed=seed)
        return call("POST", "/prompt", {"prompt": flow})[1]["prompt_id"]

    t = int(time.time())
    first, second, third = send(t), send(t + 1), send(t + 2)
    q = until(lambda: (lambda q: q if q["queue_running"] else None)(call("GET", "/queue")[1]))
    say(q and q["queue_running"][0][1] == first and [x[1] for x in q["queue_pending"]] == [second, third], "one runs, two wait", q and {k: [x[1] for x in v] for k, v in q.items()})
    call("POST", "/queue", {"delete": [second]})
    say(second not in json.dumps(call("GET", "/queue")[1]), "one that waits is deleted")
    t0 = time.time()
    call("POST", "/interrupt")
    h = until(lambda: call("GET", "/history/" + first)[1].get(first), 90)
    say(h and any(m[0] == "execution_interrupted" for m in h["status"]["messages"]), "the one that runs is interrupted (%.1f s)" % (time.time() - t0), h and h["status"])
    h = until(lambda: call("GET", "/history/" + third)[1].get(third), ARGS.patience)
    say(h and h["status"]["status_str"] == "success", "the next one is made all the same", h and h["status"])
    call("POST", "/history", {"delete": [first, third]})
    say(first not in call("GET", "/history")[1], "history entries are deleted")


def main():
    global ARGS
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("what", choices=["info", "check", "run", "protocol"])
    p.add_argument("names", nargs="*")
    p.add_argument("--model"); p.add_argument("--clip"); p.add_argument("--vae"); p.add_argument("--lora"); p.add_argument("--set", action="append")
    p.add_argument("--base"); p.add_argument("--patience", type=int, default=900, help="seconds without a word before it gives up")
    p.add_argument("--pkg", default="com.abrah.nightmare.api.debug"); p.add_argument("--port", type=int, default=8822)
    p.add_argument("--token", default=os.environ.get("NM_TOKEN")); p.add_argument("--serial")
    ARGS = phone.ARGS = p.parse_args()
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if ARGS.what in ("run", "protocol") and not ARGS.names:
        sys.exit("say which example: 01, 07 …")
    if not ARGS.base:
        phone.adb("forward", "tcp:%d" % ARGS.port, "tcp:%d" % ARGS.port)
        ARGS.base = "http://127.0.0.1:%d/t/%s/comfy" % (ARGS.port, phone.token())
    ARGS.base = ARGS.base.rstrip("/")
    globals()["do_" + ARGS.what]()
    if FAILED:
        sys.exit("\n%d not as expected: %s" % (len(FAILED), "; ".join(FAILED)))


if __name__ == "__main__":
    main()
