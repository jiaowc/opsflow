'use strict';
/**
 * 通用弹窗（core.js 的 showModal / closeModal）：Esc 关闭、焦点归还、未保存内容确认、切换语言重绘。
 * fixture：fixtures/modal.html（真实的 i18n.js、core.js、ui.js，fetch 被换成一直挂起的桩）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const FORM = '<form><input id="f" name="f"></form>';

/** 聚焦触发按钮后打开弹窗；extra 是拼在 showModal 参数后面的 JS 源码（如 options） */
async function openModal(page, body, extra) {
    await page.eval(`(() => {
        document.getElementById('trigger').focus();
        showModal('标题', ${JSON.stringify(body)}, () => {}${extra ? ', ' + extra : ''});
        return true;
    })()`);
}

/** 当前状态：通用弹窗是否开着、焦点在哪（id 或标签名）、确认框是否出现 */
function state(page) {
    return page.eval(`({
        open: isGenericModalOpen(),
        active: document.activeElement ? (document.activeElement.id || document.activeElement.tagName) : null,
        confirming: !!document.querySelector('.ui-dialog')
    })`);
}

/** 用户点进输入框并输入（真实鼠标、键盘事件） */
async function typeInto(page, selector, text) {
    await page.click(selector);
    await page.type(text);
}

/** 有改动时按 Esc，等确认框出现 */
async function escapeToConfirm(page) {
    await typeInto(page, '#f', 'a');
    await page.press('Escape');
    await page.waitFor(`!!document.querySelector('.ui-dialog')`);
}

suite('通用弹窗', '/__test__/core/modal.html', ({ test }) => {
    test('Esc 关闭，焦点回到触发按钮', async page => {
        await openModal(page, '<p>只读内容</p>');
        await page.press('Escape');
        assert.deepStrictEqual(await state(page), { open: false, active: 'trigger', confirming: false });
    });

    test('打开后焦点进入弹窗', async page => {
        await openModal(page, '<p>只读内容</p>');
        assert.strictEqual(await page.eval(`!!document.activeElement.closest('#modalContainer .modal')`), true);
    });

    test('表单没有改动（只点了输入框），Esc 直接关', async page => {
        await openModal(page, FORM);
        await page.click('#f');
        await page.press('Escape');
        assert.deepStrictEqual(await state(page), { open: false, active: 'trigger', confirming: false });
    });

    test('改了又改回原值，Esc 直接关', async page => {
        await openModal(page, FORM);
        await typeInto(page, '#f', 'a');
        await page.press('Backspace');
        await page.press('Escape');
        assert.deepStrictEqual(await state(page), { open: false, active: 'trigger', confirming: false });
    });

    test('有未保存的改动，Esc 先弹确认，弹窗不关', async page => {
        await openModal(page, FORM);
        await escapeToConfirm(page);
        const s = await state(page);
        assert.strictEqual(s.open, true);
        assert.strictEqual(await page.eval(`document.querySelector('.ui-dialog-title').textContent`),
            await page.eval(`t('common.discardChangesTitle')`));
    });

    test('确认框选「继续编辑」：弹窗不关，焦点回到输入框', async page => {
        await openModal(page, FORM);
        await escapeToConfirm(page);
        await page.click('.ui-dialog .btn-secondary');
        await page.waitFor(`!document.querySelector('.ui-dialog')`);
        assert.deepStrictEqual(await state(page), { open: true, active: 'f', confirming: false });
        assert.strictEqual(await page.eval(`document.getElementById('f').value`), 'a');
    });

    test('确认框选「放弃并关闭」：弹窗关闭，焦点回到触发按钮', async page => {
        await openModal(page, FORM);
        await escapeToConfirm(page);
        await page.click('.ui-dialog .ui-dialog-danger');
        await page.waitFor(`!isGenericModalOpen()`);
        assert.deepStrictEqual(await state(page), { open: false, active: 'trigger', confirming: false });
    });

    test('代码改值并派发的 input 事件不算改动', async page => {
        await openModal(page, FORM);
        await page.eval(`(() => {
            const f = document.getElementById('f');
            f.value = '代码回填';
            f.dispatchEvent(new Event('input', { bubbles: true }));
            return true;
        })()`);
        await page.press('Escape');
        assert.deepStrictEqual(await state(page), { open: false, active: 'trigger', confirming: false });
    });

    test('打开后异步回填的默认值不算改动（用户第一次聚焦时重取基线）', async page => {
        await openModal(page, FORM);
        await page.eval(`new Promise(r => setTimeout(() => { document.getElementById('f').value = '默认值'; r(true); }, 10))`);
        // 用户改了又改回回填后的值：和回填后的基线相同，不算改动
        await typeInto(page, '#f', 'a');
        await page.press('Backspace');
        assert.strictEqual(await page.eval(`document.getElementById('f').value`), '默认值');
        await page.press('Escape');
        assert.deepStrictEqual(await state(page), { open: false, active: 'trigger', confirming: false });
    });

    test('输入法选词中（isComposing）的 Esc 不关弹窗', async page => {
        await openModal(page, '<p>只读内容</p>');
        await page.eval(`(() => {
            document.activeElement.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', isComposing: true, bubbles: true, cancelable: true }));
            return true;
        })()`);
        assert.strictEqual((await state(page)).open, true);
        // 对照：同样的弹窗，普通 Esc 能关
        await page.press('Escape');
        assert.strictEqual((await state(page)).open, false);
    });

    test('Esc 已被别的控件 preventDefault 时不关弹窗', async page => {
        await openModal(page, '<p>只读内容</p>');
        await page.eval(`(() => {
            document.addEventListener('keydown', e => { if (e.key === 'Escape') e.preventDefault(); }, { capture: true, once: true });
            return true;
        })()`);
        await page.press('Escape');
        assert.strictEqual((await state(page)).open, true);
        await page.press('Escape');
        assert.strictEqual((await state(page)).open, false);
    });

    test('弹窗开着时切换语言，调用 onLocaleChange', async page => {
        await page.eval(`(window.__localeCalls = 0, true)`);
        await openModal(page, '<p>只读内容</p>', `{ onLocaleChange: () => { window.__localeCalls++; } }`);
        await page.eval(`(setLocale('en'), true)`);
        assert.strictEqual(await page.eval(`window.__localeCalls`), 1);
    });

    test('弹窗关闭后 onLocaleChange 注销；不传时切换语言不重绘', async page => {
        await page.eval(`(window.__localeCalls = 0, true)`);
        await openModal(page, '<p>只读内容</p>', `{ onLocaleChange: () => { window.__localeCalls++; } }`);
        await page.press('Escape');
        await page.eval(`(setLocale('en'), true)`);
        assert.strictEqual(await page.eval(`window.__localeCalls`), 0);

        await openModal(page, '<p>只读内容</p>');
        await page.eval(`(document.querySelector('#modalContainer .modal').dataset.marker = '1', true)`);
        await page.eval(`(setLocale('zh'), true)`);
        assert.strictEqual(await page.eval(`document.querySelector('#modalContainer .modal').dataset.marker`), '1');
    });

    test('切换语言后按 Esc，焦点不应落到 BODY', async page => {
        // 模拟列表页：语言切换时整块重绘，触发按钮被换成新元素
        await page.eval(`(() => {
            window.addEventListener('opsflow:localechange', () => {
                document.getElementById('list').innerHTML = '<button type="button" id="trigger">open</button>';
            });
            return true;
        })()`);
        await openModal(page, '<p>只读内容</p>', `{ onLocaleChange: () => showModal('Title', '<p>content</p>') }`);
        await page.eval(`(setLocale('en'), true)`);
        await page.press('Escape');
        const s = await state(page);
        assert.strictEqual(s.open, false);
        assert.strictEqual(s.active, 'trigger');
    });

    test('无 id 的行按钮被重绘后，按 onclick 找回同一个按钮', async page => {
        await page.eval(`(() => {
            document.getElementById('list').innerHTML = '<button type="button" onclick="noop(1)">a</button><button type="button" onclick="noop(2)">b</button>';
            window.noop = () => {};
            document.querySelector('[onclick="noop(2)"]').focus();
            showModal('标题', '<p>x</p>');
            document.getElementById('list').innerHTML = '<button type="button" onclick="noop(1)">A</button><button type="button" onclick="noop(2)">B</button>';
            return true;
        })()`);
        await page.press('Escape');
        assert.strictEqual(await page.eval(`document.activeElement.textContent`), 'B');
    });

    test('同一行多个元素 onclick 相同时，按 class 找回原来那个', async page => {
        await page.eval(`(() => {
            const row = '<button type="button" class="row-link" onclick="noop(7)">名称</button><button type="button" class="btn-edit btn-sm" onclick="noop(7)">详情</button>';
            document.getElementById('list').innerHTML = row;
            window.noop = () => {};
            document.querySelector('.btn-edit').focus();
            showModal('标题', '<p>x</p>');
            document.getElementById('list').innerHTML = row.replace('详情', 'Detail');
            return true;
        })()`);
        await page.press('Escape');
        assert.strictEqual(await page.eval(`document.activeElement.textContent`), 'Detail');
    });

    test('找不到替身时焦点退回当前页面区块', async page => {
        await page.eval(`(() => {
            document.getElementById('list').className = 'content-section active';
            document.getElementById('trigger').focus();
            showModal('标题', '<p>x</p>');
            document.getElementById('list').innerHTML = '<p>加载中</p>';
            return true;
        })()`);
        await page.press('Escape');
        assert.strictEqual((await state(page)).active, 'list');
    });
});
