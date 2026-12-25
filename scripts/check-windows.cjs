const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

function isWslHost() {
  if (process.platform !== 'linux') return false;
  if (process.env.WSL_DISTRO_NAME || process.env.WSL_INTEROP) return true;
  try {
    return /microsoft/i.test(os.release());
  } catch {
    return false;
  }
}

function isWindowsDrvFsCheckout(cwd) {
  return /^\/mnt\/[a-z]\//i.test(cwd);
}

function hasWindowsNodeModules(repoRoot) {
  const binDir = path.join(repoRoot, 'node_modules', '.bin');
  const winShims = ['vitest.cmd', 'vitest.CMD', 'vitest.ps1'];
  return winShims.some((name) => fs.existsSync(path.join(binDir, name)));
}

if (process.platform !== 'win32') {
  const cwd = process.cwd();
  const repoRoot = path.resolve(__dirname, '..');
  if ((isWslHost() && isWindowsDrvFsCheckout(cwd)) || hasWindowsNodeModules(repoRoot)) {
    console.error('This checkout uses Windows dependencies. Run project commands in Windows PowerShell, not WSL.');
    process.exitCode = 1;
  }
}
