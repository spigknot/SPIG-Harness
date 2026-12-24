#!/usr/bin/env python3
"""Impede que o APK embarque o adb-shell sem ensinar o agente a usá-lo.

No build 358 o plugin que explicava o canal foi aposentado, mas o comando continuou
no APK: a conversa tentava `su` dentro do PRoot e nunca chegava ao root nativo.
O teste antigo seguia verde porque lia o código-fonte do plugin aposentado. Aqui só
conta o que é realmente instalado no guest (managed-runtime-inputs.json) por um
componente registrado e obrigatório.
"""
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
HOST = 'dsh-app-integration'
MODULE = 'device-shell-guide.js'
COMMAND = {'asset': 'dsha-device-shell.sh', 'target': 'root/dsh-bin/adb-shell', 'executable': True}
IMPORT = "import { installDeviceShellGuide } from './device-shell-guide.js';"
CALL = 'installDeviceShellGuide(ctx);'
# Cada trecho sustenta uma regra de uso ou de segurança; reescrever exige atualizar aqui.
REQUIRED = {
    'comando de root': "adb-shell --su '<command>'",
    'uid=0 do PRoot é simulado': 'uid=0 here is simulated',
    'prova de identidade': "adb-shell --su '/system/bin/id'",
    'confirmação antes de alterar': 'wait for the user to confirm',
    'política não é contornada': '[POLICY_BLOCKED]',
    'resultado desconhecido não é repetido': '[EXECUTION_UNKNOWN]',
    'credencial da ponte': '.bridge_token',
}


def problems(root=ROOT):
    """Lista o que falta; vazia quando a instrução chega ao agente."""
    assets = Path(root) / 'app/src/main/assets'

    def load(name):
        return json.loads((assets / name).read_text(encoding='utf-8'))

    registry, installs = load('builtin-plugins.json'), load('managed-runtime-inputs.json')['installs']
    found = []
    if COMMAND not in installs:
        found.append('ADB_SHELL_NOT_INSTALLED: ' + COMMAND['target'])
    rows = [row for row in registry['plugins'] if row['name'] == HOST]
    if len(rows) != 1 or rows[0].get('internal') is not True or HOST in registry.get('retired', []):
        return found + ['GUIDE_HOST_NOT_MANDATORY: ' + HOST]
    directory = rows[0]['guestDirectory'].lstrip('/') + '/'

    def installed(name):
        matches = [row['asset'] for row in installs if row['target'] == directory + name]
        path = assets / matches[0] if len(matches) == 1 else None
        return path.read_text(encoding='utf-8') if path and path.is_file() else None

    entry, guide = installed(rows[0]['entrypoint']), installed(MODULE)
    lines = [line.strip() for line in (entry or '').splitlines()]
    if IMPORT not in lines or CALL not in lines:
        found.append('GUIDE_NOT_REGISTERED: ' + rows[0]['entrypoint'])
    if guide is None:
        found.append('GUIDE_NOT_INSTALLED: ' + MODULE)
    else:
        found += [f'GUIDE_RULE_MISSING: {rule}' for rule, text in REQUIRED.items() if text not in guide]
    return found


if __name__ == '__main__':
    failures = problems()
    if failures:
        sys.exit('DEVICE_SHELL_GUIDE: o agente ficaria sem o canal nativo\n' + '\n'.join(failures))
    print('device shell guide: ok')
