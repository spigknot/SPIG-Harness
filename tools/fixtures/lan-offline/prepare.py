#!/usr/bin/env python3
"""Generate source only, outside the checkout. Never invoke Java or a test runner."""
from pathlib import Path
import re
import sys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
MAIN = ROOT / 'app/src/main/java/com/deepseekharness/app'


def methods(filename, signatures):
    # Only top-level methods with the existing two-space indentation. A changed
    # signature or ambiguous boundary needs review, not a best-effort rewrite.
    text = (MAIN / filename).read_text(encoding='utf-8')
    chunks = []
    for signature in signatures:
        header = '  ' + signature + ' {'
        if text.count('\n' + header + '\n') != 1:
            raise ValueError('missing or ambiguous: ' + signature)
        start = text.index('\n' + header + '\n') + 1
        end = text.index('\n  }\n', start) + 4
        chunk = text[start:end]
        if re.search(r'^  \S', chunk[len(header):-1], re.M):
            raise ValueError('unexpected method boundary: ' + signature)
        chunks.append(chunk)
    return '\n\n'.join(chunks)


def http_sources():
    fixture = (HERE / 'LanHttpMemoryTest.java.in').read_text(encoding='utf-8')
    protocol = (MAIN / 'util/HttpProtocol.java').read_text(encoding='utf-8')
    if protocol.count('import java.net.Socket;') != 1:
        raise ValueError('review HTTP socket dependency')
    protocol = protocol.replace('import java.net.Socket;',
                                'import com.deepseekharness.app.LanHttpMemoryTest.Socket;')
    members = methods('LanProxyService.java', [
        'private static final class AuthState', 'static final class AuthSnapshot',
        'private static final class LanPolicy',
        'private static java.util.List<String> hostnamesFor(\n'
        '      LanPolicy policy, com.deepseekharness.app.util.LanInterfacePolicy.Binding binding)',
        'private static boolean isValidLanToken(String value)',
        'private static boolean hasDshAuth(AuthState state, long generation)',
        'private static boolean isValidDshCookie(String cookie)',
        'private static synchronized AuthSnapshot snapshotDshAuth(ProxyRun run)',
        'private static synchronized boolean isCurrentDshAuth(ProxyRun run, AuthSnapshot snapshot)',
        'private static boolean isActiveRun(ProxyRun run)',
        'private static boolean isActiveRunLocked(ProxyRun run)',
        'private static final class LanConnection', 'private static final class Exchange',
        'private static String writeCurrentRequest(\n'
        '      ProxyRun run, AuthSnapshot snapshot, String head, OutputStream out) throws IOException',
        'private static void writeLanRedirect(\n'
        '      OutputStream out, String token, String target, boolean persistent, String pairSecret)\n'
        '      throws IOException',
        'static String rewriteRequest(String head, int backend, String dshCookie)',
        'private static String rewriteResponse(String head, int responseBackendPort)',
    ])
    # No pump or worker threads. Refuse a WebSocket upgrade rather than simulate a tunnel.
    start = members.index('\n    void tunnel() throws IOException {')
    end = members.index('\n    }\n  }', start) + len('\n    }')
    members = members[:start] + '\n    void tunnel() { throw new AssertionError(); }' + members[end:]
    if fixture.count('  // @http-members@') != 1:
        raise ValueError('missing HTTP insertion point')
    fixture = fixture.replace('  // @http-members@', members)
    return {'LanHttpMemoryTest.java': fixture, 'HttpProtocol.java': protocol}


def generate():
    source = (HERE / 'LanLifecycleTest.java.in').read_text(encoding='utf-8')
    harness = methods('HarnessService.java', ['private void ensureLanListening()'])
    proxy = methods('LanProxyService.java', [
        'public static boolean hasDshAuth(long generation)',
        'private static boolean hasDshAuth(AuthState state, long generation)',
        'private static boolean isValidDshCookie(String cookie)',
        'public static boolean isRunning()', 'public static boolean isBound()',
        'public static synchronized int port(long generation)',
        'private static boolean isActiveRun(ProxyRun run)',
        'private static boolean isActiveRunLocked(ProxyRun run)',
        'private static void acceptLoop(ProxyRun run)',
        'private static void deactivateRunLocked(ProxyRun run)',
        'private static void closeRunSockets(ProxyRun run)',
        'private static void closeQuietly(ServerSocket socket)',
    ])
    for marker, code in [('  // @harness-methods@', harness), ('    // @proxy-methods@', proxy)]:
        if source.count(marker) != 1:
            raise ValueError('missing injection point')
        source = source.replace(marker, code)
    log = (HERE / 'DiagnosticLog.java.in').read_text(encoding='utf-8')
    sources = {'LanLifecycleTest.java': source, 'DiagnosticLog.java': log, **http_sources()}
    checked = '\n'.join(sources.values()).replace('java.net.SocketTimeoutException', '')
    # Static tripwire only. Compile with an explicit, Android-free classpath and
    # run only in a disposable VM with network calls blocked and audited.
    if re.search(r'\b(?:java\s*\.\s*(?:net|nio\.channels|lang\.Thread)|android|'
                 r'com\.deepseekharness\.app\.(?:LanProxyService|HarnessService)|'
                 r'ProcessBuilder|Runtime)\b', checked):
        raise ValueError('unexpected external dependency')
    return sources


if __name__ == '__main__':
    out = Path(sys.argv[1]).resolve(strict=True)
    if out.is_relative_to(ROOT) or not out.is_dir() or any(out.iterdir()):
        sys.exit('expected an empty scratch directory outside the worktree')
    for name, source in generate().items():
        with (out / name).open('x', encoding='utf-8', newline='\n') as target:
            target.write(source)
