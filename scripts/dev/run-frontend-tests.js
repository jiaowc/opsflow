#!/usr/bin/env node
/**
 * 跑前端自动化测试（真实浏览器里加载页面脚本，不改任何文件）。
 *
 *   node scripts/dev/run-frontend-tests.js
 *   node scripts/dev/run-frontend-tests.js --ext-module <模块目录>   连扩展模块的测试一起跑（可写多次；不指定时自动发现，见 ext-modules.js）
 *   node scripts/dev/run-frontend-tests.js --headed                  显示浏览器窗口（调试用）
 *   node scripts/dev/run-frontend-tests.js --shard <i>/<n>           只跑第 i 份（共 n 份，按测试文件分；CI 用它分几台机器并行），需要 Node 20.5 及以上
 *   node scripts/dev/run-frontend-tests.js <测试文件>...             只跑指定的文件
 *
 * 测试文件：core/src/test/js/、各扩展模块 src/test/js/ 和测试框架自测 frontend-test/test/ 下的 *.test.js（fixtures/ 目录除外）。
 * 写法见 frontend-test/suite.js。需要 Node 20 及以上和本机的 Chrome / Chromium（CHROME_BIN 可指定）。
 * 同时跑的测试文件数由 node --test 决定：可用核数减 1（至少 1），开头一行会打印。
 *
 * 退出码：0 全部通过（标了 todo 的已知问题不算失败）；1 有用例失败；2 环境问题（Node 版本过低、找不到浏览器、没有测试文件）。
 */
'use strict';

const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawnSync } = require('child_process');
const { findExtModules, moduleLabel } = require('./ext-modules');
const { findChrome, chromeVersion } = require('./frontend-test/browser');

const MIN_NODE_MAJOR = 20;
// --shard 透传给 node --test --test-shard，这个参数从 Node 20.5 开始才有
const MIN_SHARD_NODE = [20, 5];
const repoRoot = path.resolve(__dirname, '..', '..');
const TEST_DIR = path.join('src', 'test', 'js');

function fail(message) {
    console.error(message);
    process.exit(2);
}

const major = Number(process.versions.node.split('.')[0]);
if (major < MIN_NODE_MAJOR) {
    fail(`前端测试需要 Node ${MIN_NODE_MAJOR} 及以上（当前 ${process.version}）`);
}

let parsed;
try {
    parsed = findExtModules(repoRoot, process.argv.slice(2));
} catch (e) {
    fail(e.message);
}
const { modules } = parsed;
let headed = false;
let shard = null;
const explicitFiles = [];
for (let i = 0; i < parsed.args.length; i++) {
    const arg = parsed.args[i];
    if (arg === '--headed') headed = true;
    else if (arg === '--shard' || arg.startsWith('--shard=')) {
        const value = arg === '--shard' ? parsed.args[++i] : arg.slice('--shard='.length);
        shard = parseShard(value);
    } else if (arg.startsWith('-')) fail('不认识的参数：' + arg);
    else explicitFiles.push(path.resolve(arg));
}

/** --shard 的值：<i>/<n>，1 ≤ i ≤ n */
function parseShard(value) {
    const m = /^([1-9][0-9]*)\/([1-9][0-9]*)$/.exec(value || '');
    if (!m || Number(m[1]) > Number(m[2])) fail('--shard 的格式是 <i>/<n>，1 ≤ i ≤ n，例如 --shard 1/3（当前：' + (value || '空') + '）');
    const [nodeMajor, nodeMinor] = process.versions.node.split('.').map(Number);
    if (nodeMajor < MIN_SHARD_NODE[0] || (nodeMajor === MIN_SHARD_NODE[0] && nodeMinor < MIN_SHARD_NODE[1])) {
        fail(`--shard 需要 Node ${MIN_SHARD_NODE.join('.')} 及以上（当前 ${process.version}）；不分片可以照常运行`);
    }
    return m[1] + '/' + m[2];
}

function collect(dir) {
    if (!fs.existsSync(dir)) return [];
    const out = [];
    for (const entry of fs.readdirSync(dir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
        const full = path.join(dir, entry.name);
        if (entry.isDirectory()) {
            if (entry.name !== 'fixtures') out.push(...collect(full));
        } else if (entry.name.endsWith('.test.js')) {
            out.push(full);
        }
    }
    return out;
}

const roots = [{ label: 'core', dir: path.join(repoRoot, 'core', TEST_DIR) }]
    .concat(modules.map(m => ({ label: moduleLabel(repoRoot, m), dir: path.join(m.dir, TEST_DIR) })))
    // 测试框架自己的测试（收尾出问题时进程也要退出等），和页面测试一起跑
    .concat([{ label: '测试框架', dir: path.join(__dirname, 'frontend-test', 'test') }]);
const files = explicitFiles.length ? explicitFiles : roots.flatMap(r => collect(r.dir));
if (!files.length) {
    fail('没有找到测试文件（' + roots.map(r => path.relative(repoRoot, r.dir) || r.dir).join('、') + '）');
}
for (const f of files) {
    if (!fs.existsSync(f)) fail('测试文件不存在：' + f);
}

const chrome = findChrome();
if (!chrome) {
    fail('找不到 Chrome / Chromium。安装后重试，或用 CHROME_BIN 指定可执行文件'
        + (process.env.CHROME_BIN ? '（当前 CHROME_BIN=' + process.env.CHROME_BIN + ' 不存在）' : ''));
}

// node --test 默认同时跑「可用核数 - 1」个文件（至少 1 个）；打印出来，CI 慢时能直接看出是不是在串行跑
const cpus = typeof os.availableParallelism === 'function' ? os.availableParallelism() : os.cpus().length;
console.log('Node ' + process.version + '，' + chromeVersion(chrome) + '（' + chrome + '）；可用 CPU ' + cpus
    + ' 个，同时跑 ' + Math.max(cpus - 1, 1) + ' 个测试文件');
console.log('模块：' + roots.map(r => r.label).join('、') + '；测试文件 ' + files.length + ' 个'
    + (shard ? '，本次只跑第 ' + shard + ' 份（按文件分，由 node --test 决定每份是哪些文件）' : ''));

const env = Object.assign({}, process.env, {
    CHROME_BIN: chrome,
    // 子进程里的静态服务按同一份模块清单挂载 /ext/ 和 fixture
    OPSFLOW_EXT_MODULES: modules.map(m => m.dir).join(path.delimiter)
});
if (headed) env.OPSFLOW_FRONTEND_TEST_HEADED = '1';

const result = spawnSync(process.execPath, ['--test', '--test-reporter=spec', ...(shard ? ['--test-shard=' + shard] : []), ...files], {
    cwd: repoRoot,
    env,
    stdio: 'inherit'
});
if (result.error) fail('启动 node --test 失败：' + result.error.message);
process.exit(result.status === 0 ? 0 : 1);
