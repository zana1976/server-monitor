# ZANA_VISITOR_COLLECTOR_V2 – rein lesend, gibt nur Tageszahlen aus (keine IPs, keine Logzeilen).
# Aufruf: python3 - <hosts,komma-getrennt> <zeitzone> <since-epoch> <sekunden>
import sys, os, re, json, gzip, time, hashlib, subprocess, shutil, glob, ipaddress
from collections import Counter
from datetime import datetime, timezone

try:
    from zoneinfo import ZoneInfo
    TZ = ZoneInfo(sys.argv[2])
except Exception:
    TZ = timezone.utc

def norm(h):
    h = (h or '').strip().lower().rstrip('.')
    if h.startswith('['):
        return h
    h = h.split(':', 1)[0]
    return h[4:] if h.startswith('www.') else h

WANTED = [norm(h) for h in sys.argv[1].split(',') if h.strip()]
SINCE = float(sys.argv[3]) if len(sys.argv) > 3 else 0.0
DEADLINE = time.monotonic() + (float(sys.argv[4]) if len(sys.argv) > 4 else 240)
NOW = time.time()

BOT = re.compile(r'(?i)bot|crawl|spider|slurp|curl|wget|python|httpclient|okhttp|go-http|java/|libwww|monitor|uptime|zanaserver|headless|preview|facebookexternalhit|scan|feedfetcher|lighthouse|pingdom|statuscake|nagios|zabbix|check_http')
ASSET = re.compile(r'(?i)\.(?:css|js|mjs|map|png|jpe?g|gif|webp|svg|ico|woff2?|ttf|eot|otf|avif|mp4|webm|mp3|ogg|pdf|xml|txt|json|webmanifest|zip|gz)$')
SKIP = ('/api/', '/assets/', '/static/', '/_next/', '/wp-json/', '/wp-admin/', '/wp-includes/', '/favicon', '/robots.txt', '/.well-known/', '/sitemap')
# Interne Datenabrufe sind keine Seitenaufrufe: ein Pfadteil "api" oder "…-api"/"…_api"
# (z. B. /family/user-api/…), dazu assets/static und typische Status-Endpunkte.
INTERNAL = re.compile(r'(?i)(?:^|/)(?:[a-z0-9_.-]*[-_])?api(?:/|$)|(?:^|/)(?:assets|static|_next|whoami|healthz?|metrics|ping)(?:/|$)')

days = {h: {} for h in WANTED}
earliest = {h: None for h in WANTED}
uncertain = {h: False for h in WANTED}
sources = []
limited = False
last_hb = time.monotonic()
seen_hosts = Counter()      # Diagnose: welche Webadressen kommen in den Logs vor (alle Zeilen)
no_host_lines = 0           # Zeilen ohne Webadresse, die keiner Seite zugeordnet werden konnten

# ---------- Echte Besucher-IP hinter Cloudflare bzw. einem weiteren Proxy ----------
CF_NETS = [ipaddress.ip_network(n) for n in (
    '173.245.48.0/20', '103.21.244.0/22', '103.22.200.0/22', '103.31.4.0/22', '141.101.64.0/18',
    '108.162.192.0/18', '190.93.240.0/20', '188.114.96.0/20', '197.234.240.0/22', '198.41.128.0/17',
    '162.158.0.0/15', '104.16.0.0/13', '104.24.0.0/14', '172.64.0.0/13', '131.0.72.0/22',
    '2400:cb00::/32', '2606:4700::/32', '2803:f800::/32', '2405:b500::/32', '2405:8100::/32',
    '2a06:98c0::/29', '2c0f:f248::/32')]
ip_quality = {}   # host -> Counter(direct, cfResolved, cfUnresolved, proxyResolved, proxyUnresolved)

def real_ip(ip, cf='', xff=''):
    """Liefert (IP, Art). Nutzt CF-Connecting-IP bzw. X-Forwarded-For nur, wenn die
    direkte Gegenstelle Cloudflare oder ein internes Netz (zweiter Proxy) ist."""
    try:
        addr = ipaddress.ip_address((ip or '').strip().strip('[]').split('%')[0])
    except ValueError:
        return ip, 'direct'
    first_xff = (xff or '').split(',')[0].strip()
    if any(addr in n for n in CF_NETS):
        if cf:
            return cf.strip(), 'cfResolved'
        if first_xff:
            return first_xff, 'cfResolved'
        return ip, 'cfUnresolved'
    if addr.is_private or addr.is_loopback:
        if cf:
            return cf.strip(), 'proxyResolved'
        if first_xff:
            return first_xff, 'proxyResolved'
        return ip, 'proxyUnresolved'
    return ip, 'direct'

def heartbeat():
    global last_hb
    if time.monotonic() - last_hb > 4:
        print('ZANA_HB', flush=True)
        last_hb = time.monotonic()

def add(host, ts, ip, ua, method, path, code, guessed=False, cf='', xff=''):
    host = norm(host)
    seen_hosts[host] += 1
    if host not in days:
        return
    if earliest[host] is None or ts < earliest[host]:
        earliest[host] = ts
    if guessed:
        uncertain[host] = True
    if ts < SINCE or ts > NOW + 300:
        return
    if (method or '').upper() != 'GET' or not (200 <= code < 400):
        return
    p = (path or '').split('?', 1)[0].lower()
    if not p.startswith('/') or ASSET.search(p) or p.startswith(SKIP) or INTERNAL.search(p):
        return
    if not ua or ua == '-' or BOT.search(ua):
        return
    ip, kind = real_ip(ip, cf, xff)
    ip_quality.setdefault(host, Counter())[kind] += 1
    d = datetime.fromtimestamp(ts, TZ).strftime('%Y-%m-%d')
    e = days[host].setdefault(d, [set(), 0])
    e[0].add(hashlib.blake2b((ip + '|' + ua).encode('utf-8', 'replace'), digest_size=8).digest())
    e[1] += 1

def clf_time(s):
    return datetime.strptime(s, '%d/%b/%Y:%H:%M:%S %z').timestamp()

def iso_time(s):
    return datetime.fromisoformat(str(s).replace('Z', '+00:00')).timestamp()

NPM = re.compile(r'^\[([^\]]+)\]\s+-\s+(\d{3})\s+\S+\s+-\s+([A-Z]+)\s+\S+\s+(\S+)\s+"([^"]*)"\s+\[Client ([^\]]+)\].*?"([^"]*)"\s+"[^"]*"\s*$')
CLF = re.compile(r'^(\S+)\s+\S+\s+\S+\s+\[([^\]]+)\]\s+"([A-Z]+)\s+(\S+)[^"]*"\s+(\d{3})\s+\S+(?:\s+"[^"]*"\s+"([^"]*)")?')
VHOST = re.compile(r'^(\S+?)(?::\d+)?\s+(\S+)\s+\S+\s+\S+\s+\[([^\]]+)\]\s+"([A-Z]+)\s+(\S+)[^"]*"\s+(\d{3})\s+\S+(?:\s+"[^"]*"\s+"([^"]*)")?')
IPLIKE = re.compile(r'^(?:\d{1,3}(?:\.\d{1,3}){3}|[0-9a-fA-F:]+:[0-9a-fA-F:]*)$')

def parse_json(j, file_host):
    if 'MESSAGE' in j and isinstance(j.get('MESSAGE'), str):
        return parse_line(j['MESSAGE'], file_host)
    req = j.get('request')
    if isinstance(req, dict):  # Caddy
        hdr = req.get('headers') or {}
        found = {}
        if isinstance(hdr, dict):
            for k, v in hdr.items():
                found[k.lower()] = v[0] if isinstance(v, list) and v else str(v)
        ip = str(req.get('client_ip') or req.get('remote_ip') or req.get('remote_addr') or '')
        add(str(req.get('host', '')), float(j['ts']), ip, found.get('user-agent', ''), req.get('method'),
            str(req.get('uri', '')), int(j['status']), cf=found.get('cf-connecting-ip', ''),
            xff=found.get('x-forwarded-for', ''))
        return True
    if 'RequestHost' in j:  # Traefik
        add(str(j.get('RequestHost', '')), iso_time(j['StartUTC']), str(j.get('ClientHost', '')),
            str(j.get('request_User-Agent', '')), j.get('RequestMethod'), str(j.get('RequestPath', '')),
            int(j.get('DownstreamStatus') or 0), cf=str(j.get('request_Cf-Connecting-Ip', '')),
            xff=str(j.get('request_X-Forwarded-For', '')))
        return True
    return False

def parse_line(line, file_host):
    global no_host_lines
    line = line.strip()
    if not line:
        return False
    try:
        if line.startswith('{'):
            return parse_json(json.loads(line), file_host)
        m = NPM.match(line)
        if m:
            add(m[4], clf_time(m[1]), m[6], m[7], m[3], m[5], int(m[2]))
            return True
        first = line.split(' ', 2)
        if len(first) > 2 and not IPLIKE.match(first[0]) and IPLIKE.match(first[1]):
            m = VHOST.match(line)
            if m:
                add(m[1], clf_time(m[3]), m[2], m[7] or '', m[4], m[5], int(m[6]))
                return True
        m = CLF.match(line)
        if m and file_host:
            host, guessed = file_host
            add(host, clf_time(m[2]), m[1], m[6] or '', m[3], m[4], int(m[5]), guessed)
            return True
        if m:
            no_host_lines += 1
    except (ValueError, KeyError, TypeError, OverflowError):
        return False
    return False

def read_stream(stream, file_host):
    global limited
    for raw in stream:
        if time.monotonic() > DEADLINE:
            limited = True
            return
        heartbeat()
        if len(raw) > 65536:
            continue
        parse_line(raw.decode('utf-8', 'replace') if isinstance(raw, bytes) else raw, file_host)

# ---------- Dateien finden und Webseiten zuordnen ----------
mapping = {}       # Logdatei -> Menge von Hosts aus derselben Konfigurationsdatei
config_hosts = set()
NAME_RE = re.compile(r'^\s*(?:server_name|ServerName|ServerAlias)\s+([^;#\n]+)', re.M | re.I)
LOG_RE = re.compile(r'^\s*(?:access_log|CustomLog|TransferLog)\s+("?)(/[^"\s;]+)\1', re.M | re.I)
for base in ('/etc/nginx', '/etc/apache2', '/etc/httpd'):
    for folder, dirs, files in os.walk(base):
        for name in files:
            try:
                text = open(os.path.join(folder, name), 'r', errors='replace').read(262144)
            except OSError:
                continue
            names = set()
            for m in NAME_RE.finditer(text):
                for n in m.group(1).split():
                    names.add(norm(n))
            config_hosts |= names
            for m in LOG_RE.finditer(text):
                mapping.setdefault(os.path.realpath(m.group(2)), set()).update(names)

files = set()
for d in ('/var/log/nginx', '/var/log/apache2', '/var/log/httpd', '/var/log/caddy', '/var/log/traefik'):
    files.update(glob.glob(os.path.join(d, '*access*')))
for path in list(mapping):
    files.update(glob.glob(path + '*'))

docker = shutil.which('docker')
PROXY = re.compile(r'(?i)caddy|nginx|traefik|apache|httpd|haproxy|proxy|jc21|npm|openresty|swag')
containers = []
file_container = {}   # Logdatei aus einem Container-Volume -> Container-ID
if docker:
    try:
        out = subprocess.run([docker, 'ps', '--format', '{{.ID}}\t{{.Image}}\t{{.Names}}'], capture_output=True, timeout=10).stdout.decode()
        for row in out.splitlines():
            parts = row.split('\t')
            if len(parts) == 3 and PROXY.search(parts[1] + ' ' + parts[2]):
                containers.append(parts)
    except Exception:
        pass
    for cid, image, name in containers:
        try:
            mounts = subprocess.run([docker, 'inspect', '--format', '{{range .Mounts}}{{println .Source}}{{end}}', cid],
                                    capture_output=True, timeout=10).stdout.decode().split()
        except Exception:
            mounts = []
        for m in mounts:
            if m.startswith(('/proc', '/sys', '/dev', '/run', '/var/run')) or not os.path.isdir(m):
                continue
            for depth in ('*', '*/*', '*/*/*'):
                for f in glob.glob(os.path.join(m, depth)):
                    if 'access' in os.path.basename(f) and os.path.isfile(f):
                        files.add(f)
                        file_container[f] = cid

# ---------- Caddy: welche Seiten protokollieren überhaupt (Direktive „log“)? ----------
caddy_sites = {}   # host -> True (log vorhanden) / False (kein log)
SITE_ADDR = re.compile(r'^(?:https?://)?([^\s:/{,]+)')
def scan_caddyfile(text):
    depth = 0
    block = []
    names = []
    for raw in text.splitlines():
        line = raw.split('#', 1)[0].rstrip()
        stripped = line.strip()
        if depth == 0 and stripped.endswith('{') and not stripped.startswith(('(', '{')):
            head = stripped[:-1].strip()
            names = []
            for part in re.split(r'[\s,]+', head):
                m = SITE_ADDR.match(part) if part else None
                if m and '.' in m.group(1):
                    names.append(norm(m.group(1)))
            block = []
        elif depth >= 1:
            block.append(stripped)
        depth += line.count('{') - line.count('}')
        if depth <= 0:
            if names:
                has_log = any(re.match(r'^log(\s|$|\{)', b) for b in block) or any(b.startswith('import') for b in block)
                for n in names:
                    caddy_sites[n] = caddy_sites.get(n, False) or has_log
            names = []
            depth = 0

def read_small(path):
    try:
        with open(path, 'r', errors='replace') as f:
            return f.read(262144)
    except OSError:
        return ''

for base in ('/etc/caddy', '/usr/local/etc/caddy'):
    for f in glob.glob(os.path.join(base, '**', '*'), recursive=True):
        if os.path.isfile(f) and (os.path.basename(f) == 'Caddyfile' or f.endswith('.caddy')):
            scan_caddyfile(read_small(f))

# Welche gesuchten Webseiten bedient ein Proxy-Container laut seiner Konfiguration?
container_hosts = {}
for cid, image, name in containers:
    texts = []
    try:
        mounts = subprocess.run([docker, 'inspect', '--format', '{{range .Mounts}}{{println .Source}}{{end}}', cid],
                                capture_output=True, timeout=10).stdout.decode().split()
    except Exception:
        mounts = []
    for m in mounts:
        if os.path.isfile(m):
            cand = [m]
        elif os.path.isdir(m) and not m.startswith(('/proc', '/sys', '/dev', '/run', '/var/run')):
            cand = [f for d in ('*', '*/*', '*/*/*') for f in glob.glob(os.path.join(m, d))]
        else:
            cand = []
        for f in cand[:400]:
            b = os.path.basename(f)
            try:
                if os.path.isfile(f) and (b == 'Caddyfile' or b.endswith(('.conf', '.caddy'))) and os.path.getsize(f) < 262144:
                    t = read_small(f)
                    texts.append(t)
                    if b == 'Caddyfile' or b.endswith('.caddy'):
                        scan_caddyfile(t)
            except OSError:
                continue
    joined = '\n'.join(texts).lower()
    container_hosts[cid] = [h for h in WANTED if h in joined]

def attribution(path):
    hosts = mapping.get(os.path.realpath(re.sub(r'\.\d+(\.gz)?$', '', path))) or set()
    hit = [h for h in WANTED if h in hosts]
    if len(hit) == 1:
        return (hit[0], False)
    base = os.path.basename(path).lower()
    hit = [h for h in WANTED if h in base]
    if len(hit) == 1:
        return (hit[0], False)
    served = container_hosts.get(file_container.get(path, ''), [])
    if len(served) == 1:
        return (served[0], False)
    if len(WANTED) == 1 and not hosts:
        return (WANTED[0], True)
    return None

seen = set()
for path in sorted(files):
    if time.monotonic() > DEADLINE:
        limited = True
        break
    try:
        st = os.stat(path)
        key = (st.st_dev, st.st_ino)
        if key in seen or not os.path.isfile(path) or st.st_mtime < SINCE:
            continue
        seen.add(key)
        opener = gzip.open if path.endswith('.gz') else open
        with opener(path, 'rb') as f:
            read_stream(f, attribution(path))
        sources.append('file')
    except (OSError, EOFError):
        continue

# Docker-Ausgabe der Proxy-Container (z. B. Caddy schreibt auf stdout/stderr).
for cid, image, name in containers:
    if time.monotonic() > DEADLINE:
        limited = True
        break
    try:
        args = [docker, 'logs', cid] + (['--since', str(int(SINCE))] if SINCE > 0 else [])
        p = subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        served = container_hosts.get(cid, [])
        single = (served[0], False) if len(served) == 1 else ((WANTED[0], True) if len(WANTED) == 1 else None)
        read_stream(p.stdout, single)
        p.kill()
        sources.append('docker')
    except Exception:
        continue

# systemd-Journal der Webserver.
jc = shutil.which('journalctl')
if jc:
    for unit in ('caddy', 'nginx', 'apache2', 'httpd', 'traefik'):
        if time.monotonic() > DEADLINE:
            limited = True
            break
        try:
            args = [jc, '-u', unit + '.service', '-o', 'cat', '--no-pager', '-q']
            if SINCE > 0:
                args += ['--since', '@' + str(int(SINCE))]
            p = subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
            read_stream(p.stdout, None)
            p.kill()
        except Exception:
            continue

result = {}
for h in WANTED:
    result[h] = {
        'days': {d: [len(v[0]), v[1]] for d, v in sorted(days[h].items())},
        'earliest': earliest[h],
        'uncertain': uncertain[h],
        'lines': seen_hosts.get(h, 0),
        'caddyLog': caddy_sites.get(h),
        'ipq': dict(ip_quality.get(h, Counter())),
    }
print('ZANA_VISITS:' + json.dumps({'hosts': result, 'sources': sorted(set(sources)), 'limited': limited,
                                    'tz': str(TZ),
                                    'seenHosts': [[h, n] for h, n in seen_hosts.most_common(12) if h],
                                    'noHostLines': no_host_lines,
                                    'caddySites': caddy_sites}, separators=(',', ':')), flush=True)
