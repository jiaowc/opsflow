'use strict';
/**
 * 步骤管理里「通知」步骤的消息内容带默认值：新建、编辑没存过消息的步骤（如预置的「通知」）时自动填上，
 * 已经填过的保留原内容；仍是必填，用户清空才会被拦下。占位提示换成另一个例子，不和默认值重复。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js、ui.js、step-def.js、template.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const DEFAULT_MESSAGE = '${service} 已发布到 ${env}，镜像 ${image}，触发人 ${trigger}';

/** GET /api/pipeline-step-def/<id> 返回 stepDef，其他 GET 返回空列表 */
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

const messageBox = formId => `document.querySelector('#${formId} [name="content_message"]')`;

suite('通知步骤的消息内容默认值', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建通知步骤：消息内容自动填默认值，仍是必填，占位提示不和默认值重复', async page => {
        await stub(page);
        await page.eval(`(async () => {
            showCreateStepDefModal();
            const select = document.querySelector('#createStepDefForm [name="stepType"]');
            select.value = 'notify';
            await onStepDefTypeChange(select);
            return true;
        })()`);
        const box = await page.eval(`(() => { const el = ${messageBox('createStepDefForm')};
            return { value: el.value, required: el.required, placeholder: el.placeholder }; })()`);
        assert.strictEqual(box.value, DEFAULT_MESSAGE);
        assert.strictEqual(box.required, true, '仍应必填');
        assert.notStrictEqual(box.placeholder, DEFAULT_MESSAGE, '占位提示不应和默认值相同');
        assert.ok(box.placeholder.length > 0);
    });

    test('编辑没存过消息的通知步骤（预置「通知」）：自动填默认值', async page => {
        await stub(page, { id: 13, name: '通知', stepType: 'notify', phase: 'cd', timeoutSeconds: 60, status: 1, contentConfig: {} });
        await page.eval('(async () => { await editStepDef(13); return true; })()');
        assert.strictEqual(await page.eval(`${messageBox('editStepDefForm')}.value`), DEFAULT_MESSAGE);
    });

    test('编辑已填过消息的通知步骤：保留原内容', async page => {
        await stub(page, { id: 20, name: '发版通知', stepType: 'notify', phase: 'cd', timeoutSeconds: 60, status: 1,
            contentConfig: { message: '${service} 上线了' } });
        await page.eval('(async () => { await editStepDef(20); return true; })()');
        assert.strictEqual(await page.eval(`${messageBox('editStepDefForm')}.value`), '${service} 上线了');
    });
});
