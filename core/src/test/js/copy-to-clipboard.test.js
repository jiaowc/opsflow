'use strict';
/**
 * 复制文字的公共函数 copyToClipboard（utils.js），两步验证的「复制」也用它：
 * https 或 localhost 下用 navigator.clipboard；用 http 打开时没有这个接口，改用临时文本框复制；失败抛错，由调用方提示。
 * fixture：fixtures/copy-i18n.html（真实的 utils.js、two-factor.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** secure：有没有 navigator.clipboard；execOk：document.execCommand 的结果 */
const setup = (page, secure, execOk) => page.eval(`(() => {
    window.__copied = [];
    window.__toasts = [];
    window.notify = (message, type) => { window.__toasts.push([String(message), type]); };
    Object.defineProperty(navigator, 'clipboard', { configurable: true,
        value: ${secure} ? { writeText: async text => { window.__copied.push(text); } } : undefined });
    document.execCommand = () => { window.__copied.push(document.activeElement.value); return ${execOk}; };
    return true;
})()`);

suite('公共的复制函数', '/__test__/core/copy-i18n.html', ({ test }) => {
    test('有剪贴板接口：直接写入', async page => {
        await setup(page, true, false);
        await page.eval(`copyToClipboard('abc').then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__copied'), ['abc']);
    });

    test('没有剪贴板接口：用临时文本框复制，完了不留在页面上', async page => {
        await setup(page, false, true);
        await page.eval(`copyToClipboard('abc').then(() => true)`);
        assert.deepStrictEqual(await page.eval('[window.__copied, document.querySelectorAll("body > textarea").length]'), [['abc'], 0]);
    });

    test('复制不了：抛错，临时文本框也清掉', async page => {
        await setup(page, false, false);
        const r = await page.eval(`copyToClipboard('abc').then(() => 'ok', () => 'failed')`);
        assert.deepStrictEqual([r, await page.eval('document.querySelectorAll("body > textarea").length')], ['failed', 0]);
    });

    test('两步验证的「复制」：成功、失败各有提示', async page => {
        await setup(page, false, true);
        await page.eval(`tfCopy('codes').then(() => true)`);
        await page.eval(`(document.execCommand = () => false, true)`);
        await page.eval(`tfCopy('codes').then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__toasts'), await page.eval(`[[t('twoFactor.copied'), 'success'], [t('twoFactor.copyFailed'), 'error']]`));
    });
});
