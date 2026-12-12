# ZANA_CADDY_LOG_ENABLE_V1
# Schaltet für EINE Webseite im Caddyfile die Zugriffsprotokollierung ein („log“).
# Sicherungen: nur eine Zeile, Sicherungskopie, Prüfung der Konfiguration, Neuladen,
# Test der Webseite davor/danach – bei jedem Problem automatisch zurück zum alten Stand.
# Aufruf: python3 - <check|apply> <webadresse>
import sys, os, re, json, glob, shutil, subprocess, time, ssl, http.client

MODE = sys.argv[1] if len(sys.argv) > 1 else 'check'
def norm(h):
    h = (h or '').strip().lower().rstrip('.')
    h = re.sub(r'^https?://', '', h).split('/')[0].split(':')[0]
    return h[4:] if h.startswith('www.') else h
HOST = norm(sys.argv[2] if len(sys.argv) > 2 else '')
SITE_ADDR = re.compile(r'^(?:https?://)?([^\s:/{,]+)')

def run(args, timeout=30):
    try:
        p = subprocess.run(args, capture_output=True, timeout=timeout)
        return p.returncode, (p.stdout + p.stderr).decode('utf-8', 'replace')[-600:]
    except Exception as e:
        return 127, str(e)

def find_block(text):
    """Liefert (Zeile des Blockkopfs, hat_log, Einrückung, einzeilig) für HOST oder None."""
    lines = text.split('\n')
    depth = 0
    for i, raw in enumerate(lines):
        line = raw.split('#', 1)[0].rstrip()
        s = line.strip()
        if depth == 0 and '{' in s and not s.startswith(('(', '{')):
            head = s.split('{', 1)[0].strip()
            names = []
            for part in re.split(r'[\s,]+', head):
                m = SITE_ADDR.match(part) if part else None
                if m and '.' in m.group(1):
                    names.append(norm(m.group(1)))
            if HOST in names:
                one_line = s.count('{') != s.count('}') and not s.endswith('{') or (s.count('{') == s.count('}'))
                d = 0
                has_log = False
                indent = None
                for j in range(i, len(lines)):
                    l2 = lines[j].split('#', 1)[0].rstrip()
                    if j > i and d == 1 and l2.strip():
                        if indent is None:
                            indent = l2[:len(l2) - len(l2.lstrip())]
                        if re.match(r'^log(\s|$|\{)', l2.strip()):
                            has_log = True
                    d += l2.count('{') - l2.count('}')
                    if d <= 0 and j > i:
                        break
                return i, has_log, indent or '    ', one_line
        depth += line.count('{') - line.count('}')
        if depth < 0:
            depth = 0
    return None

# ---------- Caddyfiles und Laufweise finden ----------
candidates = []   # (Pfad auf dem Server, Laufweise)
if run(['systemctl', 'is-active', 'caddy'])[1].strip().startswith('active'):
    for f in ['/etc/caddy/Caddyfile'] + glob.glob('/etc/caddy/**/*.caddy', recursive=True):
        if os.path.isfile(f):
            candidates.append((f, {'kind': 'systemd', 'config': '/etc/caddy/Caddyfile'}))
docker = shutil.which('docker')
if docker:
    code, out = run([docker, 'ps', '--format', '{{.ID}}\t{{.Image}}\t{{.Names}}'])
    for row in out.splitlines() if code == 0 else []:
        parts = row.split('\t')
        if len(parts) != 3 or 'caddy' not in (parts[1] + parts[2]).lower():
            continue
        cid, image, name = parts
        code, mj = run([docker, 'inspect', '--format', '{{json .Mounts}}', cid])
        try:
            mounts = json.loads(mj) if code == 0 else []
        except ValueError:
            mounts = []
        for m in mounts:
            src, dst = m.get('Source', ''), m.get('Destination', '')
            if not src or not dst.startswith('/etc/caddy'):
                continue
            files = [src] if os.path.isfile(src) else [f for f in glob.glob(os.path.join(src, '**', '*'), recursive=True)
                                                       if os.path.isfile(f) and (f.endswith('Caddyfile') or f.endswith('.caddy'))]
            for f in files:
                candidates.append((f, {'kind': 'docker', 'id': cid, 'name': name, 'config': '/etc/caddy/Caddyfile'}))

target = None
for path, runtime in candidates:
    try:
        text = open(path, 'r', encoding='utf-8', errors='replace').read()
    except OSError:
        continue
    b = find_block(text)
    if b:
        target = (path, runtime, text, b)
        break

def out(obj):
    print('ZANA_CADDYLOG:' + json.dumps(obj, separators=(',', ':')), flush=True)

if target is None:
    out({'found': False, 'host': HOST, 'checked': [c[0] for c in candidates]})
    sys.exit(0)

path, runtime, text, (line, has_log, indent, one_line) = target
lines = text.split('\n')
info = {
    'found': True, 'host': HOST, 'file': path, 'line': line + 1, 'header': lines[line].strip()[:200],
    'hasLog': has_log, 'insert': indent + 'log', 'runtime': runtime, 'oneLine': one_line,
    'writable': os.access(path, os.W_OK),
}
if runtime['kind'] == 'docker':
    code, lc = run([docker, 'inspect', '--format', '{{json .HostConfig.LogConfig}}', runtime['id']])
    try:
        cfg = json.loads(lc) if code == 0 else {}
    except ValueError:
        cfg = {}
    daemon = {}
    try:
        daemon = json.load(open('/etc/docker/daemon.json'))
    except Exception:
        pass
    opts = dict(daemon.get('log-opts', {}))
    opts.update(cfg.get('Config') or {})
    driver = cfg.get('Type') or daemon.get('log-driver') or 'json-file'
    info['logRotation'] = driver not in ('json-file',) or 'max-size' in opts

if MODE != 'apply' or has_log or one_line or not info['writable']:
    out(info)
    sys.exit(0)

# ---------- Anwenden ----------
def site_code():
    """HTTP-Status der Webseite über den Server selbst (127.0.0.1), 0 = nicht erreichbar."""
    for port, secure in ((443, True), (80, False)):
        try:
            if secure:
                ctx = ssl.create_default_context(); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE
                c = http.client.HTTPSConnection('127.0.0.1', port, timeout=8, context=ctx)
                c.sock = ctx.wrap_socket(__import__('socket').create_connection(('127.0.0.1', port), 8), server_hostname=HOST)
            else:
                c = http.client.HTTPConnection('127.0.0.1', port, timeout=8)
            c.request('GET', '/', headers={'Host': HOST, 'User-Agent': 'zanaserver-check'})
            return c.getresponse().status
        except Exception:
            continue
    return 0

def write_in_place(content):
    # Gleiche Datei (Inode) behalten – wichtig für Docker-Bind-Mounts einzelner Dateien.
    with open(path, 'r+', encoding='utf-8') as f:
        f.seek(0); f.write(content); f.truncate()

def caddy(args):
    if runtime['kind'] == 'docker':
        return run([docker, 'exec', runtime['id'], 'caddy'] + args, 60)
    exe = shutil.which('caddy')
    return run([exe] + args, 60) if exe else (127, 'caddy not found')

before = site_code()
backup = path + time.strftime('.zana-backup-%Y%m%d-%H%M%S')
shutil.copy2(path, backup)
new_lines = lines[:line + 1] + [indent + 'log'] + lines[line + 1:]
write_in_place('\n'.join(new_lines))

def restore(reason, reload_again=False):
    write_in_place(text)
    if reload_again:
        if runtime['kind'] == 'docker':
            caddy(['reload', '--config', runtime['config'], '--adapter', 'caddyfile'])
        else:
            run(['systemctl', 'reload', 'caddy'])
    info.update({'applied': False, 'restored': True, 'reason': reason, 'backup': backup})
    out(info)
    sys.exit(0)

code, msg = caddy(['validate', '--config', runtime['config'], '--adapter', 'caddyfile'])
if code not in (0, 127):
    restore('validate: ' + msg.strip()[-300:])
if runtime['kind'] == 'docker':
    code, msg = caddy(['reload', '--config', runtime['config'], '--adapter', 'caddyfile'])
else:
    code, msg = run(['systemctl', 'reload', 'caddy'], 60)
if code != 0:
    restore('reload: ' + msg.strip()[-300:])
time.sleep(3)
after = site_code()
if 0 < before < 500 and not (0 < after < 500):
    restore('site check: before %d, after %d' % (before, after), reload_again=True)
info.update({'applied': True, 'backup': backup, 'before': before, 'after': after})
out(info)
