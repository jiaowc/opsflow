'use strict';
/**
 * utils.js 的 runExclusive：同一个 key 的操作进行中时不重复执行；可选禁用按钮，结束后恢复。
 * fixture：fixtures/pipeline-run-button.html（加载了真实的 utils.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 准备一个按钮和可控结束的任务：window.__finish() 让进行中的任务结束 */
async function setup(page, initiallyDisabled) {
    await page.eval(`(() => {
        document.body.insertAdjacentHTML('beforeend', '<button id="b"${initiallyDisabled ? ' disabled' : ''}>提交</button>');
        window.__runs = 0;
        window.__finishers = [];
        window.__finish = () => { window.__finishers.splice(0).forEach(fn => fn()); return true; };
        window.__task = () => { window.__runs++; return new Promise(resolve => window.__finishers.push(() => resolve('ok'))); };
        return true;
    })()`);
}

const buttonState = page => page.eval(`({ disabled: document.getElementById('b').disabled, busy: document.getElementById('b').getAttribute('aria-busy') })`);

suite('runExclusive：防重复提交', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('同一个 key 进行中再调用：不执行、返回 undefined；按钮禁用，结束后恢复', async page => {
        await setup(page, false);
        await page.eval(`(window.__first = runExclusive('k', window.__task, document.getElementById('b')), true)`);
        assert.strictEqual(await page.eval(`runExclusive('k', window.__task).then(r => r === undefined)`), true);
        assert.strictEqual(await page.eval('window.__runs'), 1);
        assert.deepStrictEqual(await buttonState(page), { disabled: true, busy: 'true' });
        assert.strictEqual(await page.eval(`(window.__finish(), window.__first)`), 'ok');
        assert.deepStrictEqual(await buttonState(page), { disabled: false, busy: null });
        // 结束后可以再执行
        await page.eval(`(runExclusive('k', window.__task), true)`);
        assert.strictEqual(await page.eval('window.__runs'), 2);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('不同 key 互不影响', async page => {
        await setup(page, false);
        await page.eval(`(runExclusive('a', window.__task), runExclusive('b', window.__task), true)`);
        assert.strictEqual(await page.eval('window.__runs'), 2);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('fn 抛错：错误照常抛给调用方，key 释放，按钮恢复', async page => {
        await setup(page, false);
        const result = await page.eval(`runExclusive('k', async () => { throw new Error('失败'); }, document.getElementById('b'))
            .then(() => 'resolved', e => e.message)`);
        assert.strictEqual(result, '失败');
        assert.deepStrictEqual(await buttonState(page), { disabled: false, busy: null });
        await page.eval(`(runExclusive('k', window.__task), true)`);
        assert.strictEqual(await page.eval('window.__runs'), 1);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('按钮原来就是禁用的：结束后仍是禁用', async page => {
        await setup(page, true);
        await page.eval(`(window.__first = runExclusive('k', window.__task, document.getElementById('b')), true)`);
        await page.eval(`(window.__finish(), window.__first.then(() => true))`);
        assert.deepStrictEqual(await buttonState(page), { disabled: true, busy: null });
        assert.deepStrictEqual(page.errors(), []);
    });
});
