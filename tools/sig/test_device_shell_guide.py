"""Vacina do build 358: instrução do adb-shell embarcada, e verificador que falha sem ela."""
import json
from pathlib import Path
import shutil
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_device_shell_guide as gate

ASSETS = 'app/src/main/assets'


class DeviceShellGuide(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.assets = self.root / ASSETS
        self.assets.mkdir(parents=True)
        for name in ('builtin-plugins.json', 'managed-runtime-inputs.json'):
            shutil.copy(gate.ROOT / ASSETS / name, self.assets / name)
        shutil.copytree(gate.ROOT / ASSETS / 'app-integration', self.assets / 'app-integration')

    def change(self, name, mutate):
        path = self.assets / name
        value = json.loads(path.read_text(encoding='utf-8'))
        mutate(value)
        path.write_text(json.dumps(value), encoding='utf-8')

    def assertProblem(self, code):
        self.assertIn(code, '\n'.join(gate.problems(self.root)))

    def test_shipped_apk_inputs_teach_the_native_channel(self):
        self.assertEqual([], gate.problems())

    def test_retiring_the_host_plugin_fails(self):
        def retire(value):
            value['plugins'] = [row for row in value['plugins'] if row['name'] != gate.HOST]
            value['retired'].append(gate.HOST)
        self.change('builtin-plugins.json', retire)
        self.assertProblem('GUIDE_HOST_NOT_MANDATORY')

    def test_making_the_host_optional_fails(self):
        def optional(value):
            next(row for row in value['plugins'] if row['name'] == gate.HOST)['internal'] = False
        self.change('builtin-plugins.json', optional)
        self.assertProblem('GUIDE_HOST_NOT_MANDATORY')

    def test_guide_left_only_in_the_source_tree_fails(self):
        def drop(value):
            value['installs'] = [row for row in value['installs'] if not row['target'].endswith('/' + gate.MODULE)]
        self.change('managed-runtime-inputs.json', drop)
        self.assertProblem('GUIDE_NOT_INSTALLED')

    def test_command_removed_from_the_apk_fails(self):
        def drop(value):
            value['installs'].remove(gate.COMMAND)
        self.change('managed-runtime-inputs.json', drop)
        self.assertProblem('ADB_SHELL_NOT_INSTALLED')

    def test_unregistered_or_commented_out_guide_fails(self):
        entry = self.assets / 'app-integration/index.js'
        source = entry.read_text(encoding='utf-8')
        self.assertIn(gate.CALL, source)
        entry.write_text(source.replace(gate.CALL, '// ' + gate.CALL), encoding='utf-8')
        self.assertProblem('GUIDE_NOT_REGISTERED')

    def test_losing_any_rule_fails(self):
        guide = self.assets / 'app-integration' / gate.MODULE
        source = guide.read_text(encoding='utf-8')
        for rule, text in gate.REQUIRED.items():
            with self.subTest(rule=rule):
                guide.write_text(source.replace(text, ''), encoding='utf-8')
                self.assertProblem('GUIDE_RULE_MISSING: ' + rule)


if __name__ == '__main__':
    unittest.main()
