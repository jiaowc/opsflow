'use strict';
/**
 * 「渲染模版」步骤的 Service 类型取自所选 Service 模版（步骤里不能单独设置）：
 * 表单在 Service 模版下拉下面显示只读说明「服务类型：xxx（取自所选 Service 模版…）」，没选模版时不显示，换模版时跟着变。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js、ui.js、step-def.js、template.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const TEMPLATES = {
    service: [
        { id: 31, name: '后端 Service', type: 'service', status: 1, serviceType: 'ClusterIP', content: 'kind: Service' },
        { id: 32, name: '对外 Service', type: 'service', status: 1, serviceType: 'NodePort', content: 'kind: Service' }
    ],
    deployment: [{ id: 21, name: '后端 Deployment', type: 'deployment', status: 1, content: 'kind: Deployment' }]
};

async function stub(page, stepDef) {
    await page.eval(`(() => {
        const templates = ${JSON.stringify(TEMPLATES)};
        const all = [].concat(templates.service, templates.deployment);
        window.notify = () => {};
        window.loadStepDefs = () => Promise.resolve();
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const u = String(url);
            const json = body => Promise.resolve(new Response(JSON.stringify(body), { status: 200 }));
            if (method === 'GET' && /\\/api\\/pipeline-step-def\\/\\d+$/.test(u)) return json(${JSON.stringify(stepDef || {})});
            let m = u.match(/\\/api\\/pipeline-template\\/list\\?type=(\\w+)/);
            if (method === 'GET' && m) return json(templates[m[1]] || []);
            m = u.match(/\\/api\\/pipeline-template\\/(\\d+)$/);
            if (method === 'GET' && m) return json(all.find(t => String(t.id) === m[1]) || {});
            if (method === 'GET') return json([]);
            return json({});
        };
        if (typeof invalidateStepTemplateCache === 'function') invalidateStepTemplateCache();
        return true;
    })()`);
}

function noteState(formSelector) {
    return `(() => {
        const el = document.querySelector('${formSelector} [data-service-type-note]');
        if (!el) return null;
        return { text: el.textContent.trim(), shown: el.style.display !== 'none' };
    })()`;
}

suite('渲染模版：Service 类型取自 Service 模版的只读说明', '/__test__/core/delete-reject.html', ({ test }) => {
    test('编辑已关联 Service 模版的步骤：下拉下面显示模版的服务类型（以模版为准，不看步骤里缓存的旧值）', async page => {
        await stub(page, {
            id: 15, name: '渲染 K8s 模版', stepType: 'render_template', phase: 'cd', timeoutSeconds: 300, status: 1,
            contentConfig: { deploymentTemplateId: '21', serviceTemplateId: '32', serviceType: 'ClusterIP' }
        });
        await page.eval('(async () => { await editStepDef(15); return true; })()');
        const note = await page.eval(noteState('#editStepDefForm'));
        assert.ok(note, '应该有服务类型说明');
        assert.ok(note.shown, JSON.stringify(note));
        assert.match(note.text, /服务类型：NodePort/);
        assert.match(note.text, /取自所选 Service 模版/);
    });

    test('新建时没选 Service 模版不显示；选了显示，换模版跟着变，清空又隐藏', async page => {
        await stub(page);
        await page.eval(`(async () => {
            showCreateStepDefModal();
            const form = document.querySelector('#createStepDefForm');
            const select = form.querySelector('[name="stepType"]');
            select.value = 'render_template';
            await onStepDefTypeChange(select);
            return true;
        })()`);
        let note = await page.eval(noteState('#createStepDefForm'));
        assert.ok(note, '应该有服务类型说明的位置');
        assert.strictEqual(note.shown, false);

        const pick = id => page.eval(`(async () => {
            const s = document.querySelector('#createStepDefForm [name="content_serviceTemplateId"]');
            s.value = '${id}';
            await onStepTemplateSelectChange(s);
            return true;
        })()`);
        await pick(31);
        note = await page.eval(noteState('#createStepDefForm'));
        assert.ok(note.shown && /服务类型：ClusterIP/.test(note.text), JSON.stringify(note));
        await pick(32);
        note = await page.eval(noteState('#createStepDefForm'));
        assert.ok(note.shown && /服务类型：NodePort/.test(note.text), JSON.stringify(note));
        await pick('');
        note = await page.eval(noteState('#createStepDefForm'));
        assert.strictEqual(note.shown, false);
    });
});
