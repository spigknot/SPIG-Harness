#!/usr/bin/env python3
"""Impede que referências ao DSHA original voltem a se passar por este fork.

A sincronização com o upstream traz textos, links e ícones de volta. Aqui ficam
bloqueados os que levam o usuário ao lugar errado. Créditos, licença, histórico e
identificadores técnicos (DSHA_*, dsha-*, Download/DSHA) continuam permitidos.
"""
import json
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
JAVA = 'app/src/main/java/com/deepseekharness/app'
ASSETS = 'app/src/main/assets'
# "DSHA" solto em um texto; não casa com DSHA_X, DSHA-X, Download/DSHA nem DSHA:tag.
BRAND = re.compile(r'(?<![A-Za-z0-9_\-/.:])DSHA(?![A-Za-z0-9_\-:/.])')
LITERAL = re.compile(r'"((?:[^"\\]|\\.)*)"')
# Usos legítimos dentro do app, com o motivo.
ALLOWED = (
    ('"DSHA"', 'etiqueta de log ou nome real da pasta pública'),
    ('格式化 DSHA', 'nome antigo aceito na leitura de registros salvos'),
    ('Format DSHA', 'nome antigo aceito na leitura de registros salvos'),
    ('# DSHA ', 'marcador gravado em arquivos do guest ou título histórico'),
    ('DSHA patch:', 'marcador de patch gerenciado'),
    ('DSHA 文件夹', 'nome real da pasta Download/DSHA'),
    ('DSHA folder', 'nome real da pasta Download/DSHA'),
    ('DSHA 插件站', 'rótulo que identifica o site externo do upstream'),
    ('DSHA plugin site', 'rótulo que identifica o site externo do upstream'),
    ('DSHA 外部网站', 'rótulo que identifica o site externo do upstream'),
    ('external DSHA site', 'rótulo que identifica o site externo do upstream'),
    ('DSHA 托管段', 'nome do bloco marcado em resolv.conf'),
)
MESSAGES = ('adb-pair.py', 'adb-shell.py', 'backup-engine.py', 'plugin-manager.py', 'register-builtin-plugins.py',
            'dsha-plugin.sh', 'gh-wrapper.sh', 'recovery-agent.js', 'recovery-profile.patch.yml',
            'destructive-policy/index.js', 'web-integration/permission-full-access.js')
ENTRY_DOCS = ('README.md', 'README-zh.md', 'BUILD.md', 'BUILD.en.md', 'CONTRIBUTING.md', 'CONTRIBUTING.en.md',
              'docs/README.md')
WRONG_PLACE = {
    'download do upstream': r'DSH-APP/DSHA/releases/(?:latest|download)|shields\.io/github/[^)\s"]*DSH-APP',
    'issues do upstream': r'DSH-APP/DSHA/issues(?![/\d])',
    'patrocínio do upstream': r'zdxjl\.com|afdian\.com|mozhenzhen\.com|docs/sponsors/',
    'grupo do upstream': r'975836806',
    'alegação de repositório oficial': r"This repository is DSHA's main|本仓库是 DSHA 的主仓库",
}
UPSTREAM_ART = re.compile(r'@drawable/dsha_brand|R\.mipmap\.ic_launcher\b|R\.mipmap\.ic_launcher_v137\b')


def allowed(line):
    for text, _ in ALLOWED:
        line = line.replace(text, '')
    return line


def problems(root=ROOT):
    root, found = Path(root), []

    def text(name):
        return (root / name).read_text(encoding='utf-8')

    for path in sorted((root / JAVA).rglob('*.java')):
        name = path.relative_to(root).as_posix()
        for number, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
            if line.lstrip().startswith(('//', '*', '/*')):
                continue
            if any(BRAND.search(m[1]) for m in LITERAL.finditer(allowed(line))):
                found.append(f'MARCA: {name}:{number}')
            if UPSTREAM_ART.search(line):
                found.append(f'ICONE: {name}:{number}')
    for name in MESSAGES:
        for number, line in enumerate(text(f'{ASSETS}/{name}').splitlines(), 1):
            if BRAND.search(line) and not line.lstrip().startswith(('#', '//', '*', '/*', '"""')) \
                    and not re.search(r'"""|不回退任何固定端口', line):
                found.append(f'MARCA: {ASSETS}/{name}:{number}')
    if 'SunsetRNE' in text(f'{ASSETS}/gh-wrapper.sh'):
        found.append('IDENTIDADE: gh-wrapper.sh')
    for path in sorted((root / 'app/src/main/res').glob('layout*/*.xml')):
        if UPSTREAM_ART.search(path.read_text(encoding='utf-8')):
            found.append('ICONE: ' + path.relative_to(root).as_posix())
    # O leitor aceita pastas antigas, mas a tela de backup deve anunciar o destino atual.
    backup_labels = {'m0058', 'm0219', 'm0377', 'x1970429', 'data248w02'}
    for base in ('messages', 'messages-extra'):
        for row in json.loads(text(f'tools/i18n/{base}.json')):
            for key in ('zh', 'en'):
                if row['id'] in backup_labels and '/SPIG-Harness' not in row[key]:
                    found.append(f'BACKUP: {row["id"]}.{key}')
                if BRAND.search(allowed(row[key])):
                    found.append(f'MARCA: tools/i18n/{base}.json {row["id"]}.{key}')
    for name in ENTRY_DOCS:
        body = text(name)
        found += [f'DOCUMENTO ({why}): {name}' for why, rule in WRONG_PLACE.items() if re.search(rule, body)]
    for name in ('README.md', 'README-zh.md'):
        if 'github.com/spigknot/SPIG-Harness/releases' not in text(name):
            found.append('DOCUMENTO (sem link para a release do fork): ' + name)
    engine = text(f'{JAVA}/core/UpdateEngine.java')
    if 'instance.disableChannel();' not in engine:
        found.append('ATUALIZACAO: o feed do upstream voltou a ficar ativo')
    return found


if __name__ == '__main__':
    failures = problems()
    if failures:
        sys.exit('REFERENCIA AO DSHA ORIGINAL se passando pelo fork\n' + '\n'.join(failures))
    print('fork references: ok')
