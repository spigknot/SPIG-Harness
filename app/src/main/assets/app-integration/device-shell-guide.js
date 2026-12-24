/**
 * Ensina ao agente o único caminho suportado até os canais nativos (Root / Shizuku / ADB).
 *
 * Fica na integração obrigatória, e não em um plugin opcional: no build 358 o guia foi
 * aposentado enquanto o adb-shell continuou no APK, e a conversa passou a tentar `su`
 * dentro do PRoot. tools/sig/check_device_shell_guide.py impede que isso se repita.
 *
 * O texto é fixo para preservar o cache de prefixo; estado e nível de política são
 * decididos pelo app a cada comando. Esta instrução não concede nem amplia permissão.
 */
const text = `# Android device commands (SPIG Harness)

This shell runs in a PRoot Linux container on the user's Android device. uid=0 here is simulated and grants no Android privileges, so \`su\`, \`/system/bin/su\` and direct calls to \`/system/bin/cmd\`, \`pm\` or \`am\` fail or lack permission. Never judge the device's root from them.

- For Android device commands use \`adb-shell '<command>'\`. Despite its name it does not require ADB: the app picks an available channel that the user enabled (root, Shizuku or ADB) and runs the command outside PRoot. When the task needs root, use \`adb-shell --su '<command>'\`.
- To verify identity, run \`adb-shell --su '/system/bin/id'\` and check the SELinux context (KernelSU shows \`u:r:ksu:s0\`). uid=0 alone proves nothing.
- Run only what the user's request needs. Before any command that changes the device, show the exact command and wait for the user to confirm; the app may not ask.
- The app policy decides what is allowed. At the default level only single recognized commands pass, without scripts or pipes.
- On [POLICY_BLOCKED], or when no channel is available, stop and relay the message. Do not retry another way (plain shell, scripts, raw ADB, screen control) or suggest a looser policy level.
- [EXECUTION_UNKNOWN] means the command may already have run: check the actual state and do not replay it.
- Never print /root/.dsh/.bridge_token or /root/.dsh/.bridge_headers.`;

export function installDeviceShellGuide(ctx) {
  // Escopo opcional: perfis sem serviço de prompt continuam iniciando normalmente.
  ctx.inject(['systemPrompt'], scoped => {
    scoped.systemPrompt.section({ name: 'spig:device-shell', order: 150, text });
  });
}
