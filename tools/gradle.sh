#!/bin/bash
# Gradle launcher for this VM.
# Fixes: force IPv4 (egress proxy intercepts IPv6 localhost daemon sockets),
# allow Basic proxy tunneling, and refresh proxy credentials (they rotate).
set -e
export JAVA_HOME=${JAVA_HOME:-$HOME/jbr21}
export GRADLE_USER_HOME=${GRADLE_USER_HOME:-$HOME/.gradle}
export JAVA_TOOL_OPTIONS="-Djava.net.preferIPv4Stack=true"
export GRADLE_OPTS="-Djava.net.preferIPv4Stack=true -Djdk.http.auth.tunneling.disabledSchemes= -Djavax.net.ssl.trustStore=$HOME/.gradle/truststore.jks -Djavax.net.ssl.trustStorePassword=changeit -Dhttps.protocols=TLSv1.2 -Djdk.tls.client.protocols=TLSv1.2 -Xmx2048m -Dfile.encoding=UTF-8"
mkdir -p "$GRADLE_USER_HOME"
# Local proxy forwarder: Gradle's HTTP client gets reset by the egress proxy
# directly, so route it through a tiny local CONNECT forwarder instead.
if ! (exec 3<>/dev/tcp/127.0.0.1/18080) 2>/dev/null; then
  nohup python3 "$(dirname "$0")/gradle-proxy.py" >/tmp/gradle-proxy.log 2>&1 &
  sleep 1
fi
python3 - << 'PY'
import os, pathlib, urllib.parse
u = urllib.parse.urlparse(os.environ.get('https_proxy', ''))
import socket
host = u.hostname
try:
    host = '127.0.0.1'
except Exception:
    pass
lines = [
    'org.gradle.daemon=false',
    'org.gradle.jvmargs=-Djava.net.preferIPv4Stack=true -Djdk.http.auth.tunneling.disabledSchemes= -Djavax.net.ssl.trustStore=' + os.path.expanduser('~/.gradle/truststore.jks') + ' -Djavax.net.ssl.trustStorePassword=changeit -Xmx2048m -Dfile.encoding=UTF-8',
    'org.gradle.java.installations.paths=' + os.path.expanduser('~/jbr21') + ',/usr/lib/jvm/java-21-openjdk-amd64',
    'org.gradle.java.installations.auto-download=false',
    'systemProp.java.net.preferIPv4Stack=true',
    'systemProp.jdk.http.auth.tunneling.disabledSchemes=',
]
if u.hostname:
    for scheme in ('http', 'https'):
        lines += [
            f'systemProp.{scheme}.proxyHost={host}',
            f'systemProp.{scheme}.proxyPort=18080',
            f'systemProp.{scheme}.nonProxyHosts=localhost|127.0.0.1',
        ]
pathlib.Path(os.environ['GRADLE_USER_HOME'], 'gradle.properties').write_text('\n'.join(lines) + '\n')
PY
exec "$HOME/gradle-9.7.1/bin/gradle" --no-daemon "$@"
