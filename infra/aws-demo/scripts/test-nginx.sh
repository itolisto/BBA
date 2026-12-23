#!/usr/bin/env bash
# Local test of infra/aws-demo/nginx.conf in Docker. No AWS call: it needs only Docker and a nginx image.
#
#   infra/aws-demo/scripts/test-nginx.sh [work-dir]        BBA_NGINX_IMAGE=nginx:1.29-alpine by default (AL2023 ships 1.28)
#
# The committed nginx.conf is mounted unchanged; a stub upstream (a second nginx in the same network namespace, so that
# 127.0.0.1:8080 is where the config expects the API) answers /api/ with the headers it received. The data files that
# box-install.sh step 5 writes into /etc/nginx/bba-origin/ are written here in the same format (keep the two in step).
# Three modes are run: the first boot (no data files), the trial phase (secret known, nothing enforced) and the cutover.
# The files go to <work-dir> (default: a new directory under $TMPDIR); containers are removed at the end, files are not.
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
CONF="$ROOT/infra/aws-demo/nginx.conf"
IMAGE="${BBA_NGINX_IMAGE:-nginx:1.29-alpine}"
WORK="${1:-$(mktemp -d "${TMPDIR:-/tmp}/bba-nginx-test.XXXXXX")}"
NAME="bba-nginx-test-$$"
STUB="$NAME-stub"
SECRET="s3cr3t0123456789abcdefghijklmnopqrstuvwx"
PASS=0
FAIL=0

mkdir -p "$WORK/web/i18n/ui" "$WORK/origin-trial" "$WORK/origin-cutover" "$WORK/logs"
# Content long enough for gzip to matter.
for f in main-LEZ6URGD.js chunk-B9uBlMoV.js polyfills-5CFQRCPP.js other.js styles-5RV3C5BW.css index.html i18n/ui/es.json; do
  python3 -I -c 'import sys; print((sys.argv[1] + " lorem ipsum dolor sit amet " * 400))' "$f" > "$WORK/web/$f"
done
# Same format as box-install.sh step 5 (put_map).
printf '"%s" 1;\n' "$SECRET" > "$WORK/origin-trial/secret.map"
: > "$WORK/origin-trial/enforce.map"
printf '"%s" 1;\n' "$SECRET" > "$WORK/origin-cutover/secret.map"
printf '"_" 1;\n' > "$WORK/origin-cutover/enforce.map"
cat > "$WORK/stub.conf" <<'EOF'
events {}
http {
  access_log off;
  server {
    listen 127.0.0.1:8080;
    default_type application/json;
    location / {
      return 200 '{"xff":"$http_x_forwarded_for","proto":"$http_x_forwarded_proto","verify":"$http_x_origin_verify","host":"$host","padding":"................................"}';
    }
  }
}
EOF

cleanup() { docker rm -f "$NAME" "$STUB" >/dev/null 2>&1 || true; }
# No EXIT trap: a command substitution may inherit it and remove the containers under the test.
trap 'cleanup; exit 130' INT TERM

ok() { PASS=$((PASS + 1)); echo "  ok   $1"; }
bad() { FAIL=$((FAIL + 1)); echo "  FAIL $1 -- $2"; }
# expect <label> <actual> <expected>
expect() { if [ "$2" = "$3" ]; then ok "$1 ($2)"; else bad "$1" "got '$2', wanted '$3'"; fi; }

start() { # <origin dir or none>
  cleanup
  local mounts=()
  [ "$1" = none ] || mounts=(-v "$1:/etc/nginx/bba-origin:ro")
  docker run -d --name "$NAME" -p 127.0.0.1::80 --tmpfs /var/log/nginx \
    -v "$CONF:/etc/nginx/nginx.conf:ro" -v "$WORK/web:/opt/bba/current/web:ro" ${mounts[@]+"${mounts[@]}"} "$IMAGE" >/dev/null || { echo "cannot start $NAME"; cleanup; exit 2; }
  docker run -d --name "$STUB" --network "container:$NAME" -v "$WORK/stub.conf:/etc/nginx/nginx.conf:ro" "$IMAGE" >/dev/null || { echo "cannot start $STUB"; cleanup; exit 2; }
  PORT="$(docker port "$NAME" 80/tcp | head -1 | sed 's/.*://')"
  for _ in $(seq 1 40); do curl -s -o /dev/null "http://127.0.0.1:$PORT/" && break; sleep 0.25; done
}

# status <path> [curl args...]
status() { local p="$1"; shift; curl -s -o /dev/null -w '%{http_code}' "$@" "http://127.0.0.1:$PORT$p"; }
# header <path> <name> [curl args...]: the value of one response header, lower-cased name, empty when absent
header() { local p="$1" n="$2"; shift 2; curl -s -D - -o /dev/null "$@" "http://127.0.0.1:$PORT$p" | tr -d '\r' | awk -v n="$(echo "$n" | tr A-Z a-z)" -F': ' 'tolower($1) == n { print $2 }'; }
# seen <field> [curl args...]: a field of the JSON the stub returned for /api/seen
seen() { local f="$1"; shift; curl -s "$@" "http://127.0.0.1:$PORT/api/seen" | python3 -I -c 'import json,sys
try: print(json.load(sys.stdin).get(sys.argv[1], "<none>"))
except ValueError: print("<not json>")' "$f"; }
# inside <url>: the status code of a request made from inside the container (peer 127.0.0.1 or the container's own address)
inside() { docker exec "$NAME" wget -S -O /dev/null "$1" 2>&1 | awk '/^ *HTTP\//{c=$2} END{print c}'; }
inside_hdr() { docker exec "$NAME" wget -q -S -O - --header "$2" "$1" 2>/dev/null; }
last_peer() { docker exec "$NAME" tail -n 50 /var/log/nginx/access.log | grep ' /api/seen' | tail -1 | sed -n 's/.* peer=\([^ ]*\) .*/\1/p'; }

echo "image $IMAGE, work dir $WORK"
SECRETH="X-Origin-Verify: $SECRET"

echo "== first boot: no bba-origin directory at all"
start none
docker exec "$NAME" nginx -t >"$WORK/logs/nginx-t-first-boot.txt" 2>&1 && ok "nginx -t passes with the data files absent" || bad "nginx -t, first boot" "$(cat "$WORK/logs/nginx-t-first-boot.txt")"
expect "GET / is served" "$(status /)" 200
seen xff -H 'X-Forwarded-For: 6.6.6.6' >/dev/null
PEER="$(last_peer)"
expect "no secret known: a forged X-Forwarded-For is dropped (peer seen by nginx: $PEER)" "$(seen xff -H 'X-Forwarded-For: 6.6.6.6')" "$PEER"
expect "no secret known: even a header that looks right gives nothing" "$(seen xff -H "$SECRETH" -H 'X-Forwarded-For: 1.2.3.4, 203.0.113.9')" "$PEER"

run_phase() { # <label> <cutover: yes|no>
  echo "== $1"
  docker exec "$NAME" nginx -t >"$WORK/logs/nginx-t-$1.txt" 2>&1 && ok "nginx -t passes" || bad "nginx -t" "$(cat "$WORK/logs/nginx-t-$1.txt")"
  echo " (a) CloudFront: the right secret"
  expect "right-most X-Forwarded-For entry" "$(seen xff -H "$SECRETH" -H 'X-Forwarded-For: 1.2.3.4, 203.0.113.9')" "203.0.113.9"
  expect "one entry" "$(seen xff -H "$SECRETH" -H 'X-Forwarded-For: 203.0.113.9')" "203.0.113.9"
  expect "X-Forwarded-Proto is https" "$(seen proto -H "$SECRETH")" "https"
  expect "the secret is not passed to the API" "$(seen verify -H "$SECRETH")" ""
  expect "Host reaches the API as sent" "$(seen host -H "$SECRETH" -H 'Host: ec2-1-2-3-4.compute-1.amazonaws.com')" "ec2-1-2-3-4.compute-1.amazonaws.com"
  echo " (c) CloudFront: an IPv6 viewer, and garbage"
  expect "IPv6 viewer" "$(seen xff -H "$SECRETH" -H 'X-Forwarded-For: 2001:db8::1')" "2001:db8::1"
  expect "IPv6 viewer behind a forged first entry" "$(seen xff -H "$SECRETH" -H 'X-Forwarded-For: 6.6.6.6, 2001:db8:85a3::8a2e:370:7334')" "2001:db8:85a3::8a2e:370:7334"
  seen xff >/dev/null; PEER="$(last_peer)"
  expect "not an address as last entry: the connection's address" "$(seen xff -H "$SECRETH" -H 'X-Forwarded-For: 1.2.3.4, <script>')" "$PEER"
  expect "an X-Forwarded-For sent twice: the last one counts" "$(seen xff -H "$SECRETH" -H 'X-Forwarded-For: 6.6.6.6' -H 'X-Forwarded-For: 203.0.113.77')" "203.0.113.77"
  echo " (b) a direct caller"
  if [ "$2" = no ]; then
    expect "no secret, forged address: the connection's own address (peer $PEER)" "$(seen xff -H 'X-Forwarded-For: 6.6.6.6')" "$PEER"
    expect "wrong secret, forged address" "$(seen xff -H 'X-Origin-Verify: nope' -H 'X-Forwarded-For: 6.6.6.6')" "$PEER"
  fi
  if [ "$2" = yes ]; then
    expect "no secret, forged address: refused" "$(status /api/seen -H 'X-Forwarded-For: 6.6.6.6')" 403
    expect "wrong secret, forged address: refused" "$(status /api/seen -H 'X-Origin-Verify: nope' -H 'X-Forwarded-For: 6.6.6.6')" 403
    expect "no secret: / is refused" "$(status /)" 403
    expect "no secret: /api/ is refused" "$(status /api/seen)" 403
    expect "wrong secret: refused" "$(status / -H 'X-Origin-Verify: nope')" 403
    expect "right secret: / is served" "$(status / -H "$SECRETH")" 200
    expect "right secret: /api/ is served" "$(status /api/seen -H "$SECRETH")" 200
    CIP="$(docker exec "$NAME" hostname -i | awk '{print $1}')"
    expect "the box's own non-loopback address without the secret (box-install's self-check)" "$(inside "http://$CIP/")" 403
  else
    expect "no secret: / is served (trial phase)" "$(status /)" 200
    expect "no secret: /api/ is served (trial phase)" "$(status /api/seen)" 200
  fi
  echo " (d) the box itself"
  expect "127.0.0.1 without the secret: /" "$(inside http://127.0.0.1/)" 200
  expect "127.0.0.1 without the secret: /api/" "$(inside http://127.0.0.1/api/seen)" 200
  expect "127.0.0.1 forging an address is still the box's own" "$(inside_hdr http://127.0.0.1/api/seen 'X-Forwarded-For: 6.6.6.6' | python3 -I -c 'import json,sys; print(json.load(sys.stdin)["xff"])')" "127.0.0.1"
  echo " caching and compression (through CloudFront: a Via header; a secret makes no difference to these)"
  local VIA=(-H "$SECRETH" -H 'Via: 1.1 abc.cloudfront.net (CloudFront)' -H 'Accept-Encoding: gzip')
  expect "hashed script: a year, immutable" "$(header /main-LEZ6URGD.js cache-control "${VIA[@]}")" "public, max-age=31536000, immutable"
  expect "hashed chunk with - and _ in the name" "$(header /chunk-B9uBlMoV.js cache-control "${VIA[@]}")" "public, max-age=31536000, immutable"
  expect "hashed style" "$(header /styles-5RV3C5BW.css cache-control "${VIA[@]}")" "public, max-age=31536000, immutable"
  expect "a script with no hash: no-cache" "$(header /other.js cache-control "${VIA[@]}")" "no-cache"
  expect "index.html: no-cache" "$(header /index.html cache-control "${VIA[@]}")" "no-cache"
  expect "a deep route answers index.html: no-cache" "$(header /inventario/existencias cache-control "${VIA[@]}")" "no-cache"
  expect "a deep route answers 200" "$(status /inventario/existencias "${VIA[@]}")" 200
  expect "/i18n: no-cache" "$(header /i18n/ui/es.json cache-control "${VIA[@]}")" "no-cache"
  expect "a removed chunk is a 404, not index.html" "$(status /chunk-ZZZZZZZZ.js "${VIA[@]}")" 404
  expect "/api/x.js reaches the API (200 from the stub)" "$(status /api/report.js "${VIA[@]}")" 200
  expect "a script is gzipped for a proxied request" "$(header /main-LEZ6URGD.js content-encoding "${VIA[@]}")" "gzip"
  expect "a style is gzipped" "$(header /styles-5RV3C5BW.css content-encoding "${VIA[@]}")" "gzip"
  expect "an API JSON answer is gzipped" "$(header /api/seen content-encoding "${VIA[@]}")" "gzip"
  expect "the page is gzipped" "$(header /index.html content-encoding "${VIA[@]}")" "gzip"
  expect "Vary: Accept-Encoding" "$(header /main-LEZ6URGD.js vary "${VIA[@]}")" "Accept-Encoding"
}

echo
start "$WORK/origin-trial"
run_phase "trial phase (secret known, nothing enforced)" no
LOGS="$(docker exec "$NAME" cat /var/log/nginx/access.log)"
case "$LOGS" in *"$SECRET"*) bad "access log" "holds the secret" ;; *) ok "the access log never holds the secret" ;; esac
case "$LOGS" in *"origin_ok=1"*"origin_ok=0"*|*"origin_ok=0"*"origin_ok=1"*) ok "the access log says whether the secret came (origin_ok)" ;; *) bad "access log" "no origin_ok=0 and 1" ;; esac
echo
start "$WORK/origin-cutover"
run_phase "cutover (secret known, enforced)" yes
LOGS="$(docker exec "$NAME" cat /var/log/nginx/access.log)"
case "$LOGS" in *"$SECRET"*) bad "access log" "holds the secret" ;; *) ok "the access log never holds the secret" ;; esac

echo
echo "passed $PASS, failed $FAIL"
cleanup
[ "$FAIL" = 0 ]
