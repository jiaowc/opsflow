'use strict';
/**
 * 测试框架自测：收尾出问题时，测试进程也必须退出，并且不留下 Chrome 进程。
 *
 * 每个用例在子进程里用 node 直接运行 fixtures/minimal-suite.js（一个最小的 suite），子进程的 TMPDIR 指向
 * 本用例专用的空目录，这样浏览器临时目录、残留的 Chrome 进程都能按这个目录精确检查，不受机器上其他运行影响。
 * 预加载脚本（node --require）用来制造故障：
 *   fixtures/fail-rm.js   删除浏览器临时目录时报 ENOTEMPTY（Chrome 子进程还在写文件时的真实报错）
 *   fixtures/fail-cdp.js  浏览器起来后，初始化时的一次 CDP 调用失败
 *   fixtures/hang-close.js Chrome 关不掉（Browser.close 和 SIGTERM 都无效），只能强杀主进程
 * 子进程超过 LIMIT_MS 没退出就算失败（「卡住」），并整组强制结束，避免自测本身卡住。
 */
const test = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');

const FIXTURES = path.join(__dirname, 'fixtures');
const SUITE = path.join(FIXTURES, 'minimal-suite.js');
/** 正常 1 秒左右；最坏情况（浏览器卡死后强杀 + 等子进程退出 + 删除重试）约 15 秒 */
const LIMIT_MS = 30000;

/** 运行最小 suite，返回 { code, timedOut, output, tmp } */
function runSuite(preload) {
    const tmp = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'opsflow-frontend-selftest-')));
    const args = (preload ? ['--require', path.join(FIXTURES, preload)] : []).concat([SUITE]);
    const env = Object.assign({}, process.env, { TMPDIR: tmp, OPSFLOW_FRONTEND_TEST_ARTIFACTS: path.join(tmp, 'artifacts') });
    delete env.NODE_TEST_CONTEXT; // 子进程按独立的 node:test 运行，结果用退出码表示
    // detached：子进程自成一组，超时时连同它起的 Chrome 一起结束
    const child = spawn(process.execPath, args, { env, detached: true, stdio: ['ignore', 'pipe', 'pipe'] });
    let output = '';
    child.stdout.on('data', d => { output += d; });
    child.stderr.on('data', d => { output += d; });
    return new Promise(resolve => {
        let timedOut = false;
        const timer = setTimeout(() => {
            timedOut = true;
            try { process.kill(-child.pid, 'SIGKILL'); } catch (e) { /* 已退出 */ }
        }, LIMIT_MS);
        child.once('close', code => {
            clearTimeout(timer);
            resolve({ code, timedOut, output, tmp });
        });
    });
}

/** 还在运行、且用到本用例临时目录的进程（浏览器的 --user-data-dir 在这个目录下） */
function leftoverProcesses(tmp) {
    try {
        return execFileSync('pgrep', ['-fl', '--', tmp], { encoding: 'utf8' }).trim();
    } catch (e) {
        return ''; // pgrep 没找到时退出码为 1
    }
}

function leftoverProfiles(tmp) {
    return fs.readdirSync(tmp).filter(name => name.startsWith('opsflow-frontend-chrome-'));
}

function cleanUp(tmp) {
    const procs = leftoverProcesses(tmp);
    if (procs) {
        for (const line of procs.split('\n')) {
            try { process.kill(Number(line.split(' ')[0]), 'SIGKILL'); } catch (e) { /* 已退出 */ }
        }
    }
    fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
}

function describe(result) {
    return '\n--- 子进程输出 ---\n' + result.output.slice(-3000);
}

test('测试框架自测：收尾出问题时测试进程也会退出', async t => {
    await t.test('对照：正常收尾，退出码 0，不留临时目录和 Chrome 进程', async () => {
        const r = await runSuite(null);
        try {
            assert.ok(!r.timedOut, LIMIT_MS / 1000 + ' 秒内没有退出' + describe(r));
            assert.strictEqual(r.code, 0, '退出码应为 0' + describe(r));
            assert.deepStrictEqual(leftoverProfiles(r.tmp), [], '浏览器临时目录没删掉' + describe(r));
            assert.strictEqual(leftoverProcesses(r.tmp), '', '还有 Chrome 进程没退出');
        } finally {
            cleanUp(r.tmp);
        }
    });

    await t.test('删不掉浏览器临时目录：只打警告，用例照常通过，进程退出', async () => {
        const r = await runSuite('fail-rm.js');
        try {
            assert.ok(!r.timedOut, '清理失败后测试进程没有退出（' + LIMIT_MS / 1000 + ' 秒后被强制结束）' + describe(r));
            assert.strictEqual(r.code, 0, '临时目录删不掉不应让测试失败' + describe(r));
            assert.match(r.output, /\[frontend-test\] 删除浏览器临时目录失败/, '应打出警告' + describe(r));
            assert.strictEqual(leftoverProcesses(r.tmp), '', '还有 Chrome 进程没退出');
        } finally {
            cleanUp(r.tmp);
        }
    });

    await t.test('浏览器初始化失败：报出原因，关掉已启动的 Chrome、删掉临时目录，进程退出', async () => {
        const r = await runSuite('fail-cdp.js');
        try {
            assert.ok(!r.timedOut, '初始化失败后测试进程没有退出（' + LIMIT_MS / 1000 + ' 秒后被强制结束）' + describe(r));
            assert.notStrictEqual(r.code, 0, '浏览器没起来，测试应失败' + describe(r));
            assert.match(r.output, /Page\.selfTestNoSuchMethod/, '报错里应有失败的 CDP 调用' + describe(r));
            assert.strictEqual(leftoverProcesses(r.tmp), '', '已启动的 Chrome 没有被关掉');
            assert.deepStrictEqual(leftoverProfiles(r.tmp), [], '浏览器临时目录没删掉' + describe(r));
        } finally {
            cleanUp(r.tmp);
        }
    });

    await t.test('Chrome 关不掉：强杀后照样删掉临时目录、不留 Chrome 进程，进程退出', async () => {
        // Linux 上主进程被强杀后，子进程还会往 profile 里写一会儿；删早了会留下目录（CI 上出现过）
        const r = await runSuite('hang-close.js');
        try {
            assert.ok(!r.timedOut, '强杀浏览器后测试进程没有退出（' + LIMIT_MS / 1000 + ' 秒后被强制结束）' + describe(r));
            assert.strictEqual(r.code, 0, '浏览器关不掉不应让测试失败' + describe(r));
            assert.strictEqual(leftoverProcesses(r.tmp), '', '还有 Chrome 进程没退出');
            assert.deepStrictEqual(leftoverProfiles(r.tmp), [], '浏览器临时目录没删掉' + describe(r));
        } finally {
            cleanUp(r.tmp);
        }
    });
});
