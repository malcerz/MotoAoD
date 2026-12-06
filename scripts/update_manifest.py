import hashlib, json, pathlib, re, subprocess, sys
apk = pathlib.Path(sys.argv[1])
badging = subprocess.check_output([sys.argv[2], "dump", "badging", str(apk)], text=True)
m = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
if not m or m[1] != "pl.motoaod" or not re.fullmatch(r"\d+\.\d+\.\d+", m[3]):
    raise SystemExit("Unexpected APK package/version")
data = dict(packageName=m[1], versionCode=int(m[2]), versionName=m[3], size=apk.stat().st_size, sha256=hashlib.sha256(apk.read_bytes()).hexdigest())
(apk.parent / "update.json").write_text(json.dumps(data, indent=2)+"\n")
print(data)
