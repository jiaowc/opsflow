'use strict';
/**
 * 组件类型扩展点的行按钮 registerComponentType({ ..., rowActions: [{ label, fn }] })：
 * - 只在该类型的组件行上出现，排在「检测」之后、「编辑」之前，样式 btn-secondary；
 * - 点击调用 window[fn](组件 id)；label 可以是 getter，随语言变化，按文字转义；
 * - 没登记 rowActions 的类型（内置类型、只登记了名称的扩展类型），行操作与原来完全一样。
 * fixture：fixtures/edit-forms.html（真实的 i18n、core.js、utils.js、ui.js 和系统模块）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const LIST = [
    { id: 1, name: 'gl', type: 'gitlab', url: 'https://gitlab.example.com', authType: 'none', status: 1 },
    { id: 2, name: 'demo-1', type: 'demo', url: 'http://demo', authType: 'none', status: 1 },
    { id: 3, name: 'plain-1', type: 'plain', url: 'http://plain', authType: 'none', status: 1 }
];

/** 渲染组件列表，返回每行操作列里按钮的文字和类名 */
const buttons = page => page.eval(`(() => {
    document.getElementById('componentList') || document.body.insertAdjacentHTML('beforeend', '<table><tbody id="componentList"></tbody></table>');
    renderComponentList(${JSON.stringify(LIST)});
    return [...document.querySelectorAll('#componentList tr')].map(tr =>
        [...tr.querySelectorAll('td:last-child .table-actions > button:not(.row-more)')].map(b => b.className + ':' + b.textContent.trim()));
})()`);

suite('组件类型扩展点的行按钮 rowActions', '/__test__/core/edit-forms.html', ({ test }) => {
    test('没有登记 rowActions：内置类型和只登记名称的扩展类型，行操作与原来一致', async page => {
        await page.eval(`(registerComponentType({ value: 'plain', label: 'Plain' }), registerComponentType({ value: 'demo', label: 'Demo' }), true)`);
        const rows = await buttons(page);
        const expected = ['btn-secondary:检测', 'btn-edit:编辑'];
        assert.deepStrictEqual(rows, [expected, expected, expected]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('登记了 rowActions 的类型：按钮在「检测」之后、「编辑」之前，点了调用 window[fn](id)；其他行不出现', async page => {
        await page.eval(`(() => {
            window.__calls = [];
            window.openDemoThing = id => window.__calls.push(id);
            registerComponentType({ value: 'demo', label: 'Demo',
                rowActions: [{ get label() { return window.__lang === 'en' ? 'Mapping' : '<映射>'; }, fn: 'openDemoThing' }] });
            registerComponentType({ value: 'plain', label: 'Plain' });
            return true;
        })()`);
        let rows = await buttons(page);
        assert.deepStrictEqual(rows[0], ['btn-secondary:检测', 'btn-edit:编辑']);
        assert.deepStrictEqual(rows[1], ['btn-secondary:检测', 'btn-secondary:<映射>', 'btn-edit:编辑']);
        assert.deepStrictEqual(rows[2], ['btn-secondary:检测', 'btn-edit:编辑']);
        await page.eval(`(() => {
            const btn = [...document.querySelectorAll('#componentList tr')[1].querySelectorAll('button')].find(b => b.textContent.includes('映射'));
            btn.click();
            return true;
        })()`);
        assert.deepStrictEqual(await page.eval(`window.__calls`), [2]);
        await page.eval(`(window.__lang = 'en', true)`);
        rows = await buttons(page);
        assert.deepStrictEqual(rows[1], ['btn-secondary:检测', 'btn-secondary:Mapping', 'btn-edit:编辑']);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('fn 不是合法的函数名时不渲染该按钮（防止拼进 onclick）', async page => {
        await page.eval(`(registerComponentType({ value: 'demo', label: 'Demo',
            rowActions: [{ label: 'bad', fn: 'alert(1);x' }, { label: 'ok', fn: 'okFn' }] }), true)`);
        const rows = await buttons(page);
        assert.deepStrictEqual(rows[1], ['btn-secondary:检测', 'btn-secondary:ok', 'btn-edit:编辑']);
        assert.deepStrictEqual(page.errors(), []);
    });
});
