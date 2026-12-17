"""Stand-ins for Discord, its gateway, the Last.fm relay and Apple's and Deezer's catalogs, for the tests: nothing leaves
the machine. Everything asked is written to the log, one JSON line each.

    python3 services.py <port> <log file>
"""
import asyncio
import base64
import hashlib
import json
import struct
import sys
import urllib.parse

PORT, LOG = int(sys.argv[1]), open(sys.argv[2], "a", buffering=1)
polls = {"discord": 0, "lastfm": 0}
refuse_scrobbles = 1  # the first one gets a page in place of a receipt, as when a relay is down


def note(what, **more):
    LOG.write(json.dumps({"what": what, **more}, ensure_ascii=False) + "\n")


def answer(path, query, body, headers):
    global refuse_scrobbles
    form = {k: v[-1] for k, v in urllib.parse.parse_qs(body, keep_blank_values=True).items()}
    ask = {k: v[-1] for k, v in urllib.parse.parse_qs(query).items()}
    if path.endswith("/oauth2/device/authorize"):
        note("device", **form)
        return 200, {"device_code": "dev", "user_code": "ABCD-EFGH", "verification_uri_complete": "https://discord.com/activate?user_code=ABCD-EFGH", "expires_in": 300, "interval": 1}
    if path.endswith("/oauth2/token"):
        note("token", **form)
        if form.get("grant_type") == "refresh_token":
            return 200, {"access_token": "fresh", "refresh_token": "r2", "expires_in": 604800}
        polls["discord"] += 1
        return (400, {"error": "authorization_pending"}) if polls["discord"] < 2 else (200, {"access_token": "access", "refresh_token": "r1", "expires_in": 604800})
    if path.endswith("/oauth2/token/revoke"):
        note("revoke", **form)
        return 200, {}
    if path.endswith("/external-assets"):
        urls = json.loads(body)["urls"]
        note("picture", urls=urls, bearer=headers.get("authorization", ""))
        return 200, [{"url": urls[0], "external_asset_path": "external/" + urls[0].rsplit("/", 2)[-2]}]
    if path == "/relay/":
        note("lastfm", **form)
        method = form.get("method")
        if method == "auth.getToken":
            return 200, {"token": "tok", "_authUrl": "https://www.last.fm/api/auth/?api_key=relays&token=tok"}
        if method == "auth.getSession":
            polls["lastfm"] += 1
            return 200, {"error": 14, "message": "not yet"} if polls["lastfm"] < 2 else {"session": {"name": "zoe", "key": "sess"}}
        if method == "track.scrobble":
            if refuse_scrobbles:
                refuse_scrobbles -= 1
                return 200, "<html>down</html>"
            return 200, {"scrobbles": {"@attr": {"accepted": 1}}}
        return 200, {"nowplaying": {}}
    if path.startswith("/itunes/"):
        note("itunes", path=path, term=ask.get("term", ""))
        if "espresso" in ask.get("term", "").lower():
            return 200, {"results": [
                {"trackName": "Espresso (Remix)", "artistName": "Someone Else", "collectionName": "X", "artworkUrl100": "https://a.mzstatic.com/wrong/100x100bb.jpg"},
                {"trackName": "Espresso", "artistName": "Sabrina Carpenter", "collectionName": "Short n' Sweet", "artworkUrl100": "https://a.mzstatic.com/right/100x100bb.jpg", "trackViewUrl": "https://music.apple.com/us/album/espresso/1?i=2&uo=4"}]}
        return 200, {"results": []}
    if path.startswith("/deezer/"):
        note("deezer", q=ask.get("q", ""))
        if "Nights" in ask.get("q", ""):
            return 200, {"data": [{"title": "Nights", "artist": {"name": "Frank Ocean"}, "album": {"title": "Blonde", "cover_xl": "https://d.dzcdn.net/nights/n.jpg"}}]}
        return 200, {"data": []}
    note("unknown", path=path)
    return 404, {}


async def gateway(reader, writer, key):
    accept = base64.b64encode(hashlib.sha1((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
    writer.write(f"HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: {accept}\r\n\r\n".encode())

    def send(message, opcode=1):
        data = message if isinstance(message, bytes) else json.dumps(message).encode()
        size = bytes([len(data)]) if len(data) < 126 else b"\x7e" + struct.pack(">H", len(data))
        writer.write(bytes([0x80 | opcode]) + size + data)

    note("gateway open")
    send({"op": 10, "d": {"heartbeat_interval": 2000}})
    try:
        while True:
            first, second = await reader.readexactly(2)
            length = second & 0x7F
            if length == 126:
                length = struct.unpack(">H", await reader.readexactly(2))[0]
            assert second & 0x80, "a client masks"
            mask = await reader.readexactly(4)
            data = bytes(c ^ mask[i % 4] for i, c in enumerate(await reader.readexactly(length)))
            if first & 0x0F == 8:
                note("gateway goodbye", code=struct.unpack(">H", data[:2])[0] if data else 0)
                break
            if first & 0x0F != 1:
                continue
            message = json.loads(data)
            note("gateway", message=message)
            if message["op"] == 1:
                send({"op": 11})
            if message["op"] == 2:
                if message["d"]["token"] == "Bearer stale":
                    send(struct.pack(">H", 4004) + b"Authentication failed.", 8)
                    continue
                send({"op": 0, "s": 1, "t": "READY", "d": {"user": {"username": "zoe", "global_name": "Zoé"}, "filler": "x" * 70}})
    except (asyncio.IncompleteReadError, ConnectionError):
        note("gateway gone")


async def serve(reader, writer):
    try:
        head = (await reader.readuntil(b"\r\n\r\n")).decode()
        lines = head.split("\r\n")
        target = lines[0].split(" ")[1]
        headers = {k.lower(): v.strip() for k, v in (line.split(":", 1) for line in lines[1:] if ":" in line)}
        if headers.get("upgrade", "").lower() == "websocket":
            await gateway(reader, writer, headers["sec-websocket-key"])
            return
        body = (await reader.readexactly(int(headers.get("content-length", 0)))).decode()
        path, _, query = target.partition("?")
        status, content = answer(path, query, body, headers)
        data = (content if isinstance(content, str) else json.dumps(content)).encode()
        writer.write(f"HTTP/1.1 {status} X\r\nContent-Length: {len(data)}\r\nConnection: close\r\n\r\n".encode() + data)
        await writer.drain()
    except (asyncio.IncompleteReadError, ConnectionError):
        pass
    finally:
        writer.close()


async def main():
    async with await asyncio.start_server(serve, "0.0.0.0", PORT) as server:
        await server.serve_forever()


asyncio.run(main())
