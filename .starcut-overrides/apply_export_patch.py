from pathlib import Path
p = Path("app/src/main/java/com/example/videostar/MainActivity.kt")
s = p.read_text()
old = 'project.add(ClipLayer(UUID.randomUUID().toString(), effect.title, TrackType.OVERLAY, durationMs=5_000))'
new = 'project.add(ClipLayer(UUID.randomUUID().toString(), effect.title, TrackType.OVERLAY, durationMs=5_000, effectId=effect.id, effectParams=mapOf("intensity" to .7f)))'
if old not in s:
    raise SystemExit("Expected effect catalog insertion was not found; refusing unsafe patch")
s = s.replace(old, new, 1)
old = 'ExportEngine(this).export1080p(source,selectedEffects.toList())'
new = 'ExportEngine(this).exportProject(source,project)'
if old not in s:
    raise SystemExit("Expected export invocation was not found; refusing unsafe patch")
s = s.replace(old, new, 1)
p.write_text(s)
