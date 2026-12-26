"""Uploads the release jars in a folder to the Modrinth project and updates its description.

usage: modrinth_upload.py <folder>     environment: VERSION (5.1.0), MODRINTH_TOKEN, DRY_RUN=true to only show the plan
"""
import json, os, re, sys, time, urllib.error, urllib.parse, urllib.request, uuid

API = "https://api.modrinth.com/v2/"
PROJECT = "dash-dashboard"
LICENSE = "AGPL-3.0-only"
AGENT = "Framepersecond/Dash release workflow"
VERSION = os.environ["VERSION"].strip()
NUMBER = re.sub(r"\.0$", "", VERSION)
DRY = os.environ.get("DRY_RUN", "").lower() == "true"
TOKEN = os.environ.get("MODRINTH_TOKEN", "").strip()
FAMILIES = {"forgedash": ("ForgeDash - Dashboard", ["neoforge"]), "fabricdash": ("FabricDash - Dashboard", ["fabric"])}


def call(method, path, data=None, content_type="application/json", auth=False):
    headers = {"User-Agent": AGENT}
    if data is not None:
        headers["Content-Type"] = content_type
    if auth:
        headers["Authorization"] = TOKEN
    for attempt in range(5):
        try:
            with urllib.request.urlopen(urllib.request.Request(API + path, data=data, method=method, headers=headers), timeout=180) as r:
                body = r.read()
                return json.loads(body) if body else None
        except urllib.error.HTTPError as e:
            text = e.read().decode("utf-8", "replace")[:400]
            if e.code not in (429, 500, 502, 503, 504) or attempt == 4:
                sys.exit(f"{method} {path} failed: {e.code} {text}")
        except OSError as e:
            if attempt == 4:
                sys.exit(f"{method} {path} failed: {e}")
        time.sleep(15 * (attempt + 1))


def order(version):
    return [int(x) for x in version.split(".")]


folder = sys.argv[1]
project = call("GET", "project/" + PROJECT)
known = {f["filename"]: v for v in call("GET", f"project/{PROJECT}/version") for f in v["files"]}
released = {v["version"] for v in call("GET", "tag/game_version")}
changelog = open(f".github/modrinth/changelog-{NUMBER}.md", encoding="utf-8").read()

jobs = []
for family, (title, loaders) in FAMILIES.items():
    found = []
    for name in os.listdir(folder):
        m = re.fullmatch(re.escape(family) + r"-mc([0-9.]+)-" + re.escape(VERSION) + r"\.jar", name)
        if m:
            found.append((m.group(1), name))
    for minecraft, name in sorted(found, key=lambda x: order(x[0])):
        jobs.append((name, title, loaders, [minecraft]))
minecraft = sorted({g for j in jobs for g in j[3]}, key=order)
jobs.append((f"dash-{VERSION}.jar", "Dash - Dashboard", ["paper", "purpur", "spigot", "bukkit"], minecraft))

missing = [j[0] for j in jobs if not os.path.isfile(os.path.join(folder, j[0]))]
unknown = [g for g in minecraft if g not in released]
if missing or unknown:
    sys.exit(f"missing files: {missing}, Minecraft versions Modrinth does not know: {unknown}")
if not DRY and not TOKEN:
    sys.exit("The repository secret MODRINTH_TOKEN is missing.")

for name, title, loaders, versions in jobs:
    if name in known:
        print("already there:", name)
        if known[name]["changelog"] != changelog:
            print("would update the changelog" if DRY else "update the changelog", name, flush=True)
            if not DRY:
                call("PATCH", "version/" + known[name]["id"], json.dumps({"changelog": changelog}).encode(), auth=True)
        continue
    print("would upload" if DRY else "upload", name, versions, loaders, flush=True)
    if DRY:
        continue
    meta = {"name": f"{title} {NUMBER}", "version_number": NUMBER, "changelog": changelog, "dependencies": [], "game_versions": versions,
            "version_type": "release", "loaders": loaders, "featured": False, "project_id": project["id"], "file_parts": ["file"],
            "primary_file": "file"}
    line = "--" + uuid.uuid4().hex
    with open(os.path.join(folder, name), "rb") as f:
        body = (f'{line}\r\nContent-Disposition: form-data; name="data"\r\nContent-Type: application/json\r\n\r\n{json.dumps(meta)}\r\n'
                f'{line}\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\nContent-Type: application/java-archive\r\n\r\n').encode() \
            + f.read() + f"\r\n{line}--\r\n".encode()
    call("POST", "version", body, "multipart/form-data; boundary=" + line[2:], auth=True)

description = open(".github/modrinth/description.md", encoding="utf-8").read()
if project["body"] != description:
    print("would update the description" if DRY else "update the description")
    if not DRY:
        call("PATCH", "project/" + project["id"], json.dumps({"body": description}).encode(), auth=True)
if project["license"]["id"] != LICENSE:
    print("would set the license" if DRY else "set the license", LICENSE)
    if not DRY:
        call("PATCH", "project/" + project["id"], json.dumps({"license_id": LICENSE}).encode(), auth=True)

# The gallery mirrors gallery.json: pictures with other titles are removed, new titles are added.
wanted = json.load(open(".github/modrinth/gallery.json", encoding="utf-8"))
titles = {g["title"] for g in wanted}
have = {g["title"] for g in project["gallery"]}
for old in project["gallery"]:
    if old["title"] not in titles:
        print("would remove picture" if DRY else "remove picture", old["title"], flush=True)
        if not DRY:
            call("DELETE", f"project/{project['id']}/gallery?" + urllib.parse.urlencode({"url": old["url"]}), auth=True)
for i, new in enumerate(wanted):
    if new["title"] in have:
        continue
    print("would add picture" if DRY else "add picture", new["title"], flush=True)
    if not DRY:
        q = {"ext": "png", "featured": str(new["featured"]).lower(), "title": new["title"], "description": new["description"], "ordering": i}
        call("POST", f"project/{project['id']}/gallery?" + urllib.parse.urlencode(q), open(new["file"], "rb").read(), "image/png", auth=True)
print("done:", len(jobs), "files")
