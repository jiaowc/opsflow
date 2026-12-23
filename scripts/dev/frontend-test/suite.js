'use strict';
/**
 * 写前端测试的入口：一个测试文件一个 suite，共用一个浏览器和静态服务，每个用例开始前重新打开 fixture。
 *
 *   const { suite } = require('<仓库根>/scripts/dev/frontend-test/suite');
 *   suite('通用弹窗', '/__test__/core/modal.html', ({ test }) => {
 *       test('Esc 关闭', async page => { ... });
 *       test('已知 bug 的复现', { todo: '修复分支 fix/xxx' }, async page => { ... });
 *   });
 *
 * 用的是 Node 内置的 node:test（用例挂在一个顶层用例下的子用例里，不依赖 before/after 钩子）。
 * 用例失败时把页面错误（未捕获异常、console.error）附在报错后面，并截图到
 * OPSFLOW_FRONTEND_TEST_ARTIFACTS（默认系统临时目录下的 opsflow-frontend-test）。
 */
const nodeTest = require('node:test');
const os = require('os');
const path = require('path');
const { launch } = require('./browser');
const { start } = require('./static-server');

function artifactsDir() {
    return process.env.OPSFLOW_FRONTEND_TEST_ARTIFACTS || path.join(os.tmpdir(), 'opsflow-frontend-test');
}

function safeName(name) {
    return name.replace(/[\\/:*?"<>|\s]+/g, '-').slice(0, 80);
}

/**
 * @param {string} name suite 名
 * @param {string} fixture 每个用例开始前打开的路径，如 /__test__/core/modal.html
 * @param {(api: {test: Function}) => void} define 同步登记用例
 */
function suite(name, fixture, define) {
    const cases = [];
    define({
        test(caseName, options, fn) {
            if (typeof options === 'function') {
                fn = options;
                options = {};
            }
            cases.push({ name: caseName, options, fn });
        }
    });

    nodeTest(name, async t => {
        const server = await start();
        let browser;
        try {
            browser = await launch();
            const page = browser.page;
            for (const c of cases) {
                await t.test(c.name, c.options, async () => {
                    await page.goto(server.url + fixture);
                    try {
                        await c.fn(page);
                    } catch (error) {
                        if (!c.options.todo) await attachDiagnostics(error, page, name, c.name);
                        throw error;
                    }
                });
            }
        } finally {
            try {
                if (browser) await browser.close();
            } finally {
                // 关浏览器出了任何问题也要关静态服务，否则它一直监听，测试进程不会退出
                await server.close();
            }
        }
    });
}

async function attachDiagnostics(error, page, suiteName, caseName) {
    const extra = [];
    const errors = page.errors();
    if (errors.length) extra.push('页面错误：\n  ' + errors.join('\n  '));
    try {
        const file = path.join(artifactsDir(), safeName(suiteName + '-' + caseName) + '.png');
        extra.push('截图：' + await page.screenshot(file));
    } catch (e) {
        extra.push('截图失败：' + e.message);
    }
    if (extra.length && error && typeof error.message === 'string') {
        error.message += '\n' + extra.join('\n');
    }
}

module.exports = { suite };
