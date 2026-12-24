"""检查源码行尾、显式依赖身份与工作流钉住；不扫私有数据或历史日志。"""
import hashlib
import json
from pathlib import Path
import re
from git_guard import git_output

ROOT = Path(__file__).resolve().parents[1]
names = git_output(["ls-files", "-z"], cwd=ROOT).decode("utf-8").split("\0")
errors = []
byte_pinned = {
    'app/src/main/assets/lan-settings-upstream-contract.json',
    'app/src/main/assets/managed-runtime-inputs.json',
    'app/src/main/assets/startup-mcp-timing-patch.json',
    'app/src/main/assets/ubuntu-tools.layout',
    'app/src/main/assets/ubuntu-tools.manifest.json',
}
byte_pinned.add("tools/mobile-server/index.js")
byte_pinned.add("app/src/main/assets/plugin-manager-policy-patch.json")
byte_pinned.add("app/src/main/assets/plugin-manager.py")
history_fixture_pins = {
    # Formerly in the runtime descriptor; retained only as historical source.
    'app/src/main/assets/builtin-plugins/dsh-auto-review/package.json': 'b9104b7a2951efc866fde576b1ac9444eb196edaeb168f83560baf39dec59e4a',
    'app/src/main/assets/builtin-plugins/dsh-computer-use-android/package.json': 'f4369f96c60730438d289e741f3bcd2caf6163837172bece282e09570cb7921e',
    'app/src/main/assets/builtin-plugins/dsh-device-shell-guide/package.json': 'a1979b18e6ad630e1712de9181d411cdb4f23777e131c77e6b0bfb3997b5d2df',
    'app/src/main/assets/builtin-plugins/dsh-web-mobile/lib/index.js': 'dcddbce73ec1052b7c02e961bac1389d227f72f1ef49f62a2f16f692e8f930ab',
    "tools/fixtures/session-interaction-v3/session-interaction-patch.json": "37f53270df43f737ec7c1d38d55cbf7e30e0cd8f21418ca8831b1582da590b37",
    "tools/fixtures/session-interaction-v3/web-integration/session-interaction.js": "df67935e0ab81e23b494119cb7b4c97e2263cd6d01a6cf9069ca6004e6e3a790",
    "tools/fixtures/rc2-upgrade-source/dsh-client-ui-workspace.js": "52765aacb6c7f96327da5d8709d8cbb30dd2957d4744a42da04c18e07fe264e5",
    "tools/fixtures/rc2-upgrade-source/dsh-client-ui-agent-preset.js": "6ecdf173de66fce620e588f10ed1e3b624725febab059fb867beefef9ae4ddb8",
}
# These frozen language sources retain their reviewed bytes. Runtime generators
# use the signed descriptor; native catalogues and notes have explicit CI pins.
language_generator_pins = {
    "tools/i18n/web-translations/ar.json",
    "tools/i18n/web-translations/ko.json",
    "tools/i18n/web-translations/la.json",
    "tools/i18n/web-translations/zh-Hant.json",
}
language_source_pins = {
    "docs/releases/build197-changes.ar.md": "a96ff6d4f58886938ada1197aa758da75a19ef378c2347830128ca71eda00030",
    "docs/releases/build197-changes.la.md": "24a72be4658c4874920e25f430bbbfdd912ce7d6deb74b428dd9cd32daabcaaa",
    "docs/releases/build197-changes.pt.md": "9c84cad387a0496aa7a0affa9c8a2ee6617ff5d747236e1ebcce84723cbf8500",
    "tools/i18n/translations-extra/ar.json": "06b263b33ba115ca14875777239504f4c6a7c0023d72d2be0a0f6bb91c156aa1",
    "tools/i18n/translations-extra/fr.json": "3f160470d750bd300d0024112d4ed32e8d69f2762e8bdf478d16329ab0065efb",
    "tools/i18n/translations-extra/ja.json": "490204d81dd293b954b96a1b982132292bd9b18b79c937541f30132eb3453488",
    "tools/i18n/translations-extra/ko.json": "b020f5cbdea4840fdb9a5cd28d3a106302d28bc05bd2b3111f72e0721d80a3a4",
    "tools/i18n/translations-extra/pt.json": "3e0412b183fd3cc8c98d977fd85204df82f24dcc9f4da21f63ec4713b90f0484",
    "tools/i18n/translations-extra/ru.json": "96e997dc880e15ea73d72243b6323b48f90c36060a0d252683934f7e2155d865",
    "tools/i18n/translations/ar.json": "a4e80c9e107b9c0971cabb2c593ab9f1a39c17619d83f6a10e29f76774e5de1a",
    "tools/i18n/translations/fr.json": "fa3c02cc2d98aec92e23dce495950cbbfe250158a3af712344cf7208043af9a9",
    "tools/i18n/translations/ja.json": "81b2bf99804cb56761cd13338e34389286228095cb1cf316344a2b7107507293",
    "tools/i18n/translations/ko.json": "042f4532012daf4fb29fb7a1d6bd80c2a78c71e413e9ebdb54051a7998ae11ad",
    "tools/i18n/translations/pt.json": "cacabb9d8233232707e667142d9d4b1a2e3c5010a1ec875d93431c9a8d13ff4f",
    "tools/i18n/translations/ru.json": "c43608c93a6cd3a9e86116dd68000761f870af93864fabec1f681cb83331909b",
}
descriptor = json.loads((ROOT / "app/src/main/assets/runtime-descriptor.json").read_text(encoding="utf-8"))
binary = {".so", ".bin", ".jar", ".aar", ".gz", ".tgz", ".zip", ".png", ".jpg", ".webp", ".pdf", ".keystore"}
for name in names:
    path = ROOT / name
    # Rust vendor 是上游原始字节树（行尾由 .cargo-checksum.json 绑定），不参与 CRLF 规范化检查；
    # 许可证副本按 vendor 精确字节保存，同样豁免。
    if name.startswith('rust/vendor/') or name.startswith('app/src/main/assets/licenses/rust/'):
        continue
    if not path.is_file() or path.suffix in binary or name.startswith('tools/history/') or name in byte_pinned or name in history_fixture_pins or name in language_generator_pins or name in language_source_pins:
        continue
    value = path.read_bytes()
    if b"\0" not in value and b"\r\n" in value:
        errors.append("CRLF: " + name)
# 外部 action 必须钉到完整 commit；仓库内的 ./.github/actions 与 ./.github/workflows
# 节点随同一 commit 审阅，本身也在此扫描。
workflow_files = sorted((ROOT / ".github/workflows").glob("*.yml"))
workflow_files += sorted((ROOT / ".github/actions").glob("*/action.yml"))
for path in workflow_files:
    for selected in re.findall(r"uses:\s*([^\s#]+)", path.read_text(encoding="utf-8")):
        if re.fullmatch(r"\./\.github/(?:actions/[\w-]+|workflows/_node-[\w-]+\.yml)", selected):
            if not (ROOT / selected[2:]).exists():
                errors.append("MISSING_LOCAL_ACTION: " + selected)
            continue
        if not re.fullmatch(r"[\w.-]+/[\w.-]+@[0-9a-f]{40}", selected):
            errors.append("UNPINNED_ACTION: " + str(path.relative_to(ROOT)))
if "mavenLocal()" in (ROOT / "settings.gradle").read_text(encoding="utf-8"):
    errors.append("UNCONTROLLED_MAVEN_LOCAL")
for path in (ROOT / "app/src/main/java").rglob("*.java"):
    if path.name != "Ids.java" and "[a-f0-9]{8}-" in path.read_text(encoding="utf-8"):
        errors.append("DUPLICATE_UUID_PATTERN: " + path.relative_to(ROOT).as_posix())
history_paths = ["tools/history/_byte-policy." + ext for ext in ("py", "java", "md", "txt", "sh", "xml", "json", "cjs")]
history_paths.append("tools/history/LICENSE")
history_paths.extend(sorted(byte_pinned))
history_paths.extend(sorted(history_fixture_pins))
history_paths.extend(sorted(language_generator_pins))
history_paths.extend(sorted(language_source_pins))
for name, expected in history_fixture_pins.items():
    path = ROOT / name
    if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        errors.append("HISTORICAL_FIXTURE_BYTES: " + name)
attributes = git_output(
    ["check-attr", "-z", "text", "eol", "--", *history_paths], cwd=ROOT
).rstrip(b"\0").split(b"\0")
for at in range(0, len(attributes), 3):
    if attributes[at + 2] != b"unset":
        errors.append("HISTORY_BYTE_NORMALIZATION: " + attributes[at].decode("utf-8"))
for name in sorted(byte_pinned):
    expected = (descriptor["launcherInputs"].get("generator:" + name) if name == "tools/mobile-server/index.js"
                else descriptor["inputs"].get(name.removeprefix("app/src/main/assets/")))
    if not re.fullmatch("[a-f0-9]{64}", expected or "") or hashlib.sha256((ROOT / name).read_bytes()).hexdigest() != expected:
        errors.append("PINNED_BYTE_DIGEST: " + name)
language_pins = dict(language_source_pins)
for name in language_generator_pins:
    language_pins[name] = descriptor["launcherInputs"].get("generator:" + name)
for name, expected in sorted(language_pins.items()):
    path = ROOT / name
    if not re.fullmatch("[a-f0-9]{64}", expected or "") or not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest() != expected:
        errors.append("PINNED_LANGUAGE_BYTES: " + name)
toolchain = json.loads((ROOT / "ci/toolchain.lock.json").read_text(encoding="utf-8"))
wrapper = (ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text(encoding="utf-8")
if "gradle-" + toolchain["gradle"] + "-" not in wrapper or "distributionSha256Sum=" not in wrapper:
    errors.append("GRADLE_IDENTITY")
if errors:
    raise SystemExit("\n".join(errors))
print("PASS tracked text LF or verified exact managed byte pins, pinned Actions, explicit Maven/Gradle identities, shared UUID validation and history byte policy")
