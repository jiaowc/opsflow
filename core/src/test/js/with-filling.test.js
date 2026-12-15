'use strict';
/**
 * 公共函数 withFilling / isFilling（utils.js）：异步回填期间给元素打标记，保存前检查；回填结束或出错后标记都要去掉。
 * fixture：fixtures/pipeline-run-button.html（加载了真实的 utils.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

suite('withFilling / isFilling', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('回填期间元素自己和外层容器都算在回填，结束后不算；返回 fn 的结果', async page => {
        const result = await page.eval(`(async () => {
            document.body.insertAdjacentHTML('beforeend', '<form id="f"><div id="row"></div></form>');
            const form = document.getElementById('f');
            const row = document.getElementById('row');
            let release;
            const pending = withFilling(row, () => new Promise(r => { release = r; }));
            const during = [isFilling(row), isFilling(form)];
            release('done');
            const value = await pending;
            return { during, after: [isFilling(row), isFilling(form)], value };
        })()`);
        assert.deepStrictEqual(result, { during: [true, true], after: [false, false], value: 'done' });
    });

    test('回填出错：标记照样去掉，错误照常抛出', async page => {
        const result = await page.eval(`(async () => {
            const el = document.createElement('div');
            let message = null;
            try { await withFilling(el, async () => { throw new Error('boom'); }); } catch (e) { message = e.message; }
            return { message, filling: isFilling(el) };
        })()`);
        assert.deepStrictEqual(result, { message: 'boom', filling: false });
    });

    test('同一个元素上叠了两次回填：两次都结束才算回填完', async page => {
        const result = await page.eval(`(async () => {
            const el = document.createElement('div');
            let r1, r2;
            const a = withFilling(el, () => new Promise(r => { r1 = r; }));
            const b = withFilling(el, () => new Promise(r => { r2 = r; }));
            r1(); await a;
            const mid = isFilling(el);
            r2(); await b;
            return [mid, isFilling(el), isFilling(null)];
        })()`);
        assert.deepStrictEqual(result, [true, false, false]);
    });
});
