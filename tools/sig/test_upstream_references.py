"""O verificador precisa falhar quando uma referência ao DSHA original volta."""
from pathlib import Path
import sys
import tempfile
import shutil
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_upstream_references as gate


class UpstreamReferences(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temporary = tempfile.TemporaryDirectory()
        cls.root = Path(cls.temporary.name)
        names = [f'{gate.ASSETS}/{n}' for n in gate.MESSAGES] + list(gate.ENTRY_DOCS)
        names += ['tools/i18n/messages.json', 'tools/i18n/messages-extra.json',
                  f'{gate.JAVA}/core/UpdateEngine.java', f'{gate.JAVA}/util/BackupTaskKinds.java',
                  'app/src/main/res/layout/update_hero.xml']
        for name in names:
            target = cls.root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(gate.ROOT / name, target)

    @classmethod
    def tearDownClass(cls):
        cls.temporary.cleanup()

    def assertCaught(self, name, before, after, code):
        path = self.root / name
        original = path.read_text(encoding='utf-8')
        self.assertIn(before, original)
        try:
            path.write_text(original.replace(before, after, 1), encoding='utf-8')
            self.assertIn(code, '\n'.join(gate.problems(self.root)))
        finally:
            path.write_text(original, encoding='utf-8')

    def test_repository_is_clean(self):
        self.assertEqual([], gate.problems())
        self.assertEqual([], gate.problems(self.root))

    def test_upstream_brand_in_app_text_is_caught(self):
        self.assertCaught(f'{gate.JAVA}/core/UpdateEngine.java', '安装包不是 SPIG Harness', '安装包不是 DSHA', 'MARCA')
        self.assertCaught(f'{gate.ASSETS}/recovery-agent.js', 'SPIG Harness Recovery', 'DSHA Recovery', 'MARCA')
        self.assertCaught('tools/i18n/messages.json', '安装包不是 SPIG Harness', '安装包不是 DSHA', 'MARCA')

    def test_upstream_icon_and_update_feed_are_caught(self):
        self.assertCaught('app/src/main/res/layout/update_hero.xml', '@mipmap/spig_ic_launcher', '@drawable/dsha_brand', 'ICONE')
        self.assertCaught(f'{gate.JAVA}/core/UpdateEngine.java', 'instance.disableChannel();', '', 'ATUALIZACAO')

    def test_upstream_links_in_entry_documents_are_caught(self):
        fork = 'https://github.com/spigknot/SPIG-Harness/issues'
        for link, code in (('https://github.com/DSH-APP/DSHA/issues', 'issues'),
                           ('https://github.com/DSH-APP/DSHA/releases/latest', 'download'),
                           ('https://afdian.com/a/dsha_apk', 'patroc')):
            with self.subTest(link=link):
                self.assertCaught('README.md', fork, link, 'DOCUMENTO (' + code)

    def test_backup_destination_cannot_revert_to_the_legacy_folder(self):
        self.assertCaught('tools/i18n/messages-extra.json', '下载/SPIG-Harness', '下载/DSHA', 'BACKUP')

    def test_technical_names_and_credit_stay_allowed(self):
        for text in ('"DSHA_HOME"', '"DSHA-data-v5"', '"Download/DSHA/%s"', 'Log.w("DSHA", error)'):
            self.assertFalse(any(gate.BRAND.search(m[1]) for m in gate.LITERAL.finditer(gate.allowed(text))), text)
        self.assertIn('https://github.com/DSH-APP/DSHA)', (gate.ROOT / 'README.md').read_text(encoding='utf-8'))


if __name__ == '__main__':
    unittest.main()
