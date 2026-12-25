"""Embedded core wrapper. Started from Java via Chaquopy.

PUBLIC SOURCE NOTE
------------------
In release builds the bot core ships encrypted (_coreblob.py) and is
decrypted and executed in memory only, using two key halves (one from
Java/Vault, one encoded in this module). Neither the encrypted payload
nor either key half is included in this public repository, so this
wrapper cannot load a real core here. It fails loudly and clearly
instead of silently starting with a wrong key.

Flask serves FIRST (own thread) so /status and /log answer during login;
login runs in a separate thread; errors surface via /status.
"""
import base64, hashlib, hmac, os, struct, sys, threading, traceback, types, zlib

_server = None
_state = {"running": False, "error": None}
_botcore = None

# Second key half (B). SECRET in release builds -- empty in public source.
_B = []


def _load_botcore(key_a, workdir):
    global _botcore
    if _botcore is not None:
        return _botcore
    if not _B or not str(key_a or "").strip():
        raise RuntimeError(
            "bot core not included in this public build: "
            "_coreblob.py and both key halves are private "
            "(see README > Building).")
    import _coreblob
    key_b = bytes(v ^ 0x3C ^ ((i * 13) & 0xFF) for i, v in enumerate(_B)).decode()
    master = hashlib.sha256((str(key_a) + key_b).encode()).digest()
    nonce = base64.b64decode(_coreblob.N)
    ct = base64.b64decode(_coreblob.D)
    tag = base64.b64decode(_coreblob.T)
    expect = hmac.new(master, b"tag" + nonce + ct, hashlib.sha256).digest()
    if not hmac.compare_digest(tag, expect):
        raise RuntimeError("core integrity check failed")
    plain = bytearray()
    counter = 0
    while len(plain) < len(ct):
        plain += hmac.new(master, nonce + struct.pack(">I", counter),
                          hashlib.sha256).digest()
        counter += 1
    src = zlib.decompress(bytes(c ^ k for c, k in zip(ct, plain)))
    mod = types.ModuleType("botcore")
    mod.__file__ = os.path.join(workdir, "botcore.py")
    sys.modules["botcore"] = mod
    exec(compile(src, "botcore", "exec"), mod.__dict__)
    _botcore = mod
    return mod


def start(uid, password, workdir, native_dir="", version_override="", key_a=""):
    global _server
    if _state["running"]:
        return "already-running"
    os.makedirs(workdir, exist_ok=True)
    os.chdir(workdir)
    os.environ["FF_EVENTS_FILE"] = os.path.join(workdir, "events.jsonl")
    botcore = _load_botcore(key_a, workdir)
    botcore.CONFIG["account"] = {"uid": str(uid).strip(), "password": str(password)}
    botcore.CONFIG["owner_filter"] = False
    botcore.CONFIG["client_version_override"] = str(version_override or "").strip()
    botcore.AUTOREPLY["enabled"] = False
    botcore.clear_error()
    botcore.log.info("core starting")
    botcore.NATIVE_LIB_DIR = str(native_dir or "")
    botcore.start_audio_bridge()
    from werkzeug.serving import make_server
    _server = make_server("127.0.0.1", 8000, botcore.app, threaded=True)
    threading.Thread(target=_server.serve_forever, daemon=True).start()

    def login_thread():
        try:
            botcore.async_loop.run(botcore.account_pool.load_and_connect())
            if not botcore.account_pool.accounts and not botcore.LAST_ERROR.get("error"):
                botcore.set_error("login", "login finished but no account connected")
        except Exception as e:
            _state["error"] = repr(e)
            botcore.set_error("core", f"core start error: {e!r}")
            botcore.log.error(traceback.format_exc())

    threading.Thread(target=login_thread, daemon=True).start()
    _state["running"] = True
    _state["error"] = None
    return "started"


def stop():
    global _server
    if _server is not None:
        try:
            botcore = _botcore
            if botcore is not None:
                for bot in list(botcore.account_pool.accounts):
                    try:
                        botcore.async_loop.run(bot.close())
                    except Exception:
                        pass
                botcore.account_pool.accounts.clear()
                botcore.account_pool.loaded = False
                botcore.account_pool.loading = False
        except Exception:
            pass
        try:
            _server.shutdown()
        except Exception:
            pass
        _server = None
    _state["running"] = False
    return "stopped"


def state():
    return str(_state)
