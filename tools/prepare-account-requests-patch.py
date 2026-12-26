#!/usr/bin/env python3
"""Generate narrow account request patches from hash-locked official 0.3.0-rc.5 modules."""
import argparse
import hashlib
import json
import re
from pathlib import Path
from source_text import write_text, matches_text

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'app/src/main/assets'
VERSION = '0.3.0-rc.5'
SERVER = '@deepseek-ai/dsh-deepseek-account/lib/index.js'
CLIENT = '@deepseek-ai/dsh-client-ui-settings-account/lib/client.js'
HASHES = {
    SERVER: '23f282775261fc30c27c6283245f57a03db6bd2c0916ddc6dda2828e4c689742',
    CLIENT: 'b97a0415e5e5ef345018d45c9bcdd92a58fcdf9dd4dcc12048c0b815e90a45c0',
}


def generate(modules):
    lock = json.loads((ROOT / 'tools/dsh-runtime/package-lock.json').read_text(encoding='utf8'))
    sources = {}
    for module, digest in HASHES.items():
        file = modules / module
        data = file.read_bytes()
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError('ACCOUNT_REQUEST_OFFICIAL_SOURCE_CHANGED: ' + module)
        package = json.loads(file.parent.parent.joinpath('package.json').read_text(encoding='utf8'))
        locked = lock['packages']['node_modules/' + package['name']]
        if package['version'] != VERSION or locked['version'] != VERSION:
            raise ValueError('ACCOUNT_REQUEST_PACKAGE_VERSION_CHANGED')
        sources[module] = data.decode('utf8')

    source = sources[SERVER]
    patches = []
    def patch(before, after):
        if source.count(before) != 1 or before == after:
            raise ValueError('ACCOUNT_REQUEST_ANCHOR_CHANGED')
        patches.append(dict(before=before, after=after))

    # 只改诊断信息；保留上游对取消、响应大小、业务错误和过期凭据的处理。
    start = source.index('async function platformAnswer(')
    stop = '\t\tawait reader.cancel().catch(() => void 0);\n\t\treader.releaseLock();\n\t}\n}'
    before = source[start:source.index(stop, start) + len(stop)]
    report = '''\tconst requestId = dshaAccountRequestSequence = (dshaAccountRequestSequence + 1) >>> 0;
\tconst report = (category, status) => {
\t\ttry {
\t\t\tconst safeStatus = Number.isInteger(status) && status >= 100 && status <= 599 ? status : 0;
\t\t\tconsole.error("[deepseek-account] " + JSON.stringify({ requestId, category, status: safeStatus }));
\t\t} catch {}
\t};
'''
    after = '// DSHA_ACCOUNT_REQUEST_DIAGNOSTICS_V1: fixed categories, no raw response or URL.\nlet dshaAccountRequestSequence = 0;\n' + before.replace('\tconst path = new URL(url).pathname;\n', '\tnew URL(url);\n' + report)
    for code, args in [('no-response', '"no-response"'), ('expired', '"expired", response.status'),
                       ('network', 'response.ok ? "missing-body" : response.status === 403 ? "forbidden" : response.status === 429 ? "rate-limited" : response.status >= 500 ? "server-error" : "http-error", response.status')]:
        pattern = r'console\.error\("\[deepseek-account\] request failed", \{[^}]*errorCode: "' + code + r'"[^}]*\}\)'
        after, count = re.subn(pattern, 'report(' + args + ')', after)
        if count != 1:
            raise ValueError('ACCOUNT_REPORT_ANCHOR_CHANGED:' + code)
    first = after.index('console.error("[deepseek-account] response rejected"')
    last = after.index('\t\t});\n', first) + len('\t\t});\n')
    after = after[:first] + 'report(error instanceof AccountUnauthorizedError ? "expired" : stage, response.status);\n' + after[last:]
    patch(before, after)
    patch('\t\tdetailsLifetime = new AbortController();',
          '''\t\tdetailsLifetime = new AbortController();
\t\t// DSHA_ACCOUNT_PROFILE_SINGLE_FLIGHT_V1: scoped to this service and credential lifetime.
\t\tprofileReads = new Map();''')
    # 复用原始读取流程；只合并同一身份、同一有效期和同一请求头的并发读取。
    start = source.index('\t\tasync getDetail(field, headers, captured) {')
    end = source.index('\n\t\t}', start) + len('\n\t\t}')
    before = source[start:end]
    pos = before.index('\t\t\ttry {')
    body = before[pos:before.rindex('\n\t\t}')]
    after = before[:pos] + '\t\t\tconst read = async () => {\n'
    after += '\n'.join('\t' + line for line in body.splitlines()) + '\n\t\t\t};\n'
    after += '''\t\t\tif (field !== "profile") return read();
\t\t\tlet key;
\t\t\ttry {
\t\t\t\tconst wire = [...new Headers(accountHeaders(headers, stored.token))];
\t\t\t\tkey = createHash("sha256").update(JSON.stringify([this.origin, stored.issuer, stored.token, wire])).digest("hex");
\t\t\t} catch { return read(); }
\t\t\tconst previous = this.profileReads.get(key);
\t\t\tif (previous?.lifetime === lifetime) return previous.promise;
\t\t\tconst pending = { lifetime, promise: void 0 };
\t\t\tpending.promise = read().finally(() => {
\t\t\t\tif (this.profileReads.get(key) === pending) this.profileReads.delete(key);
\t\t\t});
\t\t\tthis.profileReads.set(key, pending);
\t\t\treturn pending.promise;
\t\t}'''
    patch(before, after)
    patch('''\t\tinvalidateDetails() {
\t\t\tthis.lastProfile = void 0;''',
          '''\t\tinvalidateDetails() {
\t\t\tthis.profileReads.clear();
\t\t\tthis.lastProfile = void 0;''')

    client_before = 'if(value?.status===`failed`)console.error(`[deepseek-account] account read failed`,{field});'
    if sources[CLIENT].count(client_before) != 1:
        raise ValueError('ACCOUNT_CLIENT_DIAGNOSTIC_ANCHOR_CHANGED')
    client_patches = [dict(before=client_before, after='''/* DSHA_ACCOUNT_CLIENT_DIAGNOSTIC_V1: only fixed categories may reach the console. */
if(value?.status===`failed`){try{console.error(`[deepseek-account] account read failed `+JSON.stringify({field:field===`profile`||field===`balance`?field:`other`}))}catch{}}''')]
    results = {}
    for name, module, edits in [('deepseek-account-requests-patch.json', SERVER, patches),
                               ('deepseek-account-client-diagnostic-patch.json', CLIENT, client_patches)]:
        package_name = module.split('/lib/')[0]
        recipe = dict(version=1, dshVersion=VERSION, module=module,
                      sourceSha256=HASHES[module], packageIntegrity=lock['packages']['node_modules/' + package_name]['integrity'],
                      purpose='Report a bounded account-read category in a single console argument without payload or raw exception.' if module == CLIENT else 'Coalesce only equivalent in-flight profile reads; preserve credential and wire behavior; log bounded non-secret HTTP diagnostics as one string.',
                      patches=edits)
        results[name] = json.dumps(recipe, ensure_ascii=False, indent=2) + '\n'
    return results


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--modules', type=Path)
    parser.add_argument('--check', action='store_true')
    args = parser.parse_args()
    modules = args.modules
    if modules is None:
        pointer = json.loads((ROOT / 'app/build/test-runtimes/current.json').read_text(encoding='utf8'))
        modules = Path(pointer['raw']) / 'node_modules'
    for name, expected in generate(modules).items():
        target = ASSETS / name
        if args.check:
            if not matches_text(target, expected):
                raise ValueError('ACCOUNT_REQUEST_PATCH_STALE: ' + name)
        else:
            write_text(target, expected, encoding='utf8')
    print('PASS locked account request patches ' + ('match generated source' if args.check else 'generated'))


if __name__ == '__main__':
    main()
