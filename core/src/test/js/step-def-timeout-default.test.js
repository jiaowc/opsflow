'use strict';
/**
 * 新建步骤时超时可以不填：表单不再预填 60，留空提交 timeoutSeconds 为 null，由后端按配置的默认值保存
 * （opsflow.pipeline.step-default-timeout-seconds，默认 3600 秒）；填了的照填的提交，编辑时回显已保存的值。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js、ui.js、step-def.js、template.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

async function stub(page, stepDef) {
    await page.eval(`(() => {
        window.notify = () => {};
        window.loadStepDefs = () => Promise.resolve();
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const u = String(url);
            if (method === 'GET' && /\\/api\\/pipeline-step-def\\/\\d+$/.test(u)) {
                return Promise.resolve(new Response(${JSON.stringify(JSON.stringify(stepDef || {}))}, { status: 200 }));
            }
            if (method === 'GET') return Promise.resolve(new Response('[]', { status: 200 }));
            return Promise.resolve(new Response('{}', { status: 200 }));
        };
        return true;
    })()`);
}

async function openCreate(page) {
    await page.eval(`(async () => {
        showCreateStepDefModal();
        const form = document.querySelector('#createStepDefForm');
        form.querySelector('[name="name"]').value = '构建';
        const select = form.querySelector('[name="stepType"]');
        select.value = 'checkout';
        await onStepDefTypeChange(select);
        return true;
    })()`);
}

suite('步骤超时：不填按系统默认', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建步骤：超时输入框不预填 60、不是必填，占位提示说明留空按系统默认', async page => {
        await stub(page);
        await openCreate(page);
        const box = await page.eval(`(() => { const el = document.querySelector('#createStepDefForm [name="timeoutSeconds"]');
            return { value: el.value, required: el.required, placeholder: el.placeholder }; })()`);
        assert.strictEqual(box.value, '');
        assert.strictEqual(box.required, false);
        assert.ok(!/60/.test(box.placeholder), box.placeholder);
        assert.match(box.placeholder, /默认/);
    });

    test('新建步骤：超时留空时提交 null，填了提交填的值', async page => {
        await stub(page);
        await openCreate(page);
        const empty = await page.eval(`collectStepDefFormData(document.querySelector('#createStepDefForm')).timeoutSeconds`);
        assert.strictEqual(empty, null);
        const filled = await page.eval(`(() => { const f = document.querySelector('#createStepDefForm');
            f.querySelector('[name="timeoutSeconds"]').value = '1800';
            return collectStepDefFormData(f).timeoutSeconds; })()`);
        assert.strictEqual(filled, 1800);
    });

    test('填了小于 1 的超时仍然拦下', async page => {
        await stub(page);
        await openCreate(page);
        const data = await page.eval(`(() => { const f = document.querySelector('#createStepDefForm');
            f.querySelector('[name="timeoutSeconds"]').value = '0';
            return collectStepDefFormData(f); })()`);
        assert.strictEqual(data, null);
    });

    test('编辑步骤：回显已保存的超时', async page => {
        await stub(page, { id: 15, name: 'RuoYi 后端构建', stepType: 'checkout', phase: 'ci', timeoutSeconds: 60, status: 1, contentConfig: {} });
        await page.eval('(async () => { await editStepDef(15); return true; })()');
        assert.strictEqual(await page.eval(`document.querySelector('#editStepDefForm [name="timeoutSeconds"]').value`), '60');
    });
});
