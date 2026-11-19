const { spawn } = require('child_process');
const fs = require('fs');
const prompt = fs.readFileSync('/mnt/c/Users/swastika/OneDrive/Desktop/pos-hybrid/prompt.txt', 'utf8');
const child = spawn('omnirush', ['-p', prompt], { stdio: 'inherit', cwd: '/mnt/c/Users/swastika/OneDrive/Desktop/pos-hybrid' });
child.on('exit', (code) => process.exit(code));
child.on('error', (err) => { console.error(err); process.exit(1); });
