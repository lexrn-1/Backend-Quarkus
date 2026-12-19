// Runs inside the emulator image. Node is available; neither curl nor real credentials are needed.
const checks = [
  ['http://127.0.0.1:9099/emulator/v1/projects/demo-app-meet/config', [200]],
  ['http://127.0.0.1:8085/v1/projects/demo-app-meet/databases/(default)/documents/demo/sprint0', [200, 404]],
];
try {
  await Promise.all(checks.map(async ([url, accepted]) => {
    const response = await fetch(url, {
      headers: { Authorization: 'Bearer owner' },
      signal: AbortSignal.timeout(3000),
    });
    await response.arrayBuffer();
    if (!accepted.includes(response.status)) throw new Error(`Emulator ${url}: HTTP ${response.status}`);
  }));
} catch (error) {
  console.error(error.message);
  process.exitCode = 1;
}
