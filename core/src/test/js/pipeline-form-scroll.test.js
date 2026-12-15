'use strict';
/**
 * 流水线模版新建/编辑表单的滚动：以前表单写死行内 max-height: 80vh + overflow-y: auto，加上弹窗标题和按钮栏
 * 超过 .modal 的 90vh，步骤多时出现两层滚动条、「确认」被挤到下面。
 * 现在改用公共类 .modal-form-scroll（和模版管理的 .tpl-form 同一条规则）：max-height: calc(90vh - 184px)、overflow-y: auto，
 * 表单自己滚动并留出标题和按钮栏，弹窗本身不再滚动。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js、ui.js、pipeline.js、step-def.js、system.js、style.css），
 * 测试浏览器窗口 1280 宽。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 换掉 fetch：GET 一律返回空数组，写请求不发出 */
async function stub(page) {
    await page.eval(`(() => {
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.hasPermission = () => true;
        window.notify = () => {};
        window.fetch = (url, opts) => (opts && opts.method && opts.method !== 'GET')
            ? new Promise(() => {})
            : Promise.resolve(new Response('[]'));
        return true;
    })()`);
}

/** 打开弹窗后量表单：行内样式、class、计算后的 max-height / overflow-y，以及期望的 90vh - 184px */
async function measure(page, openScript, formId) {
    await stub(page);
    return page.eval(`(async () => {
        await (${openScript});
        await new Promise(r => setTimeout(r, 200));
        const form = document.getElementById(${JSON.stringify(formId)});
        const style = getComputedStyle(form);
        return {
            inlineMaxHeight: form.style.maxHeight,
            inlineOverflow: form.style.overflowY || form.style.overflow,
            scrollClass: form.classList.contains('modal-form-scroll'),
            maxHeight: parseFloat(style.maxHeight),
            overflowY: style.overflowY,
            expected: window.innerHeight * 0.9 - 184
        };
    })()`);
}

function assertScrollForm(state, label) {
    assert.strictEqual(state.inlineMaxHeight, '', label + ' 不应写行内 max-height：' + JSON.stringify(state));
    assert.strictEqual(state.inlineOverflow, '', label + ' 不应写行内 overflow：' + JSON.stringify(state));
    assert.strictEqual(state.scrollClass, true, label + ' 应带 modal-form-scroll：' + JSON.stringify(state));
    assert.ok(Math.abs(state.maxHeight - state.expected) < 1, label + ' max-height 应为 calc(90vh - 184px)：' + JSON.stringify(state));
    assert.strictEqual(state.overflowY, 'auto', label + '：' + JSON.stringify(state));
}

suite('流水线模版表单：只有表单自己滚动', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建流水线模版：表单用 modal-form-scroll，不写行内高度', async page => {
        assertScrollForm(await measure(page, 'showAddPipelineModal()', 'createPipelineForm'), '新建');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('编辑流水线模版：表单用 modal-form-scroll，不写行内高度', async page => {
        const pipeline = { id: 1, name: '后端构建部署', pipelineType: 'cicd', status: 1, steps: [] };
        assertScrollForm(await measure(page, `showEditPipelineModal(${JSON.stringify(pipeline)})`, 'editPipelineForm'), '编辑');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('内容超出一屏：只有表单一层滚动条，弹窗本身不滚动，「确认」按钮在视口内', async page => {
        await stub(page);
        const state = await page.eval(`(async () => {
            await showAddPipelineModal();
            await new Promise(r => setTimeout(r, 200));
            const form = document.getElementById('createPipelineForm');
            // 模拟步骤很多：往表单末尾塞一段 2000px 高的内容
            form.insertAdjacentHTML('beforeend', '<div style="height:2000px"></div>');
            const modal = document.querySelector('#modalContainer .modal');
            const buttons = [...modal.querySelectorAll('button')].filter(b => b.offsetParent);
            const confirm = buttons[buttons.length - 1];
            const rect = confirm.getBoundingClientRect();
            return {
                formScrolls: form.scrollHeight > form.clientHeight,
                modalScrolls: modal.scrollHeight > modal.clientHeight + 1,
                confirmText: confirm.textContent.trim(),
                confirmVisible: rect.top >= 0 && rect.bottom <= window.innerHeight
            };
        })()`);
        assert.deepStrictEqual(state, { formScrolls: true, modalScrolls: false, confirmText: '确认', confirmVisible: true });
    });
});
