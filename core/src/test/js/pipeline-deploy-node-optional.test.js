'use strict';
/**
 * 流水线不再必选部署节点（在哪里执行由目标集群的「连接方式」决定）：
 * - 新建模版不显示「部署节点」，有 CD 步骤也能保存；
 * - 已选过部署节点的模版继续显示，注明只对未设置连接方式的集群有效，可以清空；原节点不在列表里时保留原值；
 * - 模版列表没有部署节点时不显示「-」或「本机」；
 * - 构建记录原样显示 deployNodeDisplay，没有值时不当成「本机」。
 * fixture：fixtures/delete-reject.html（真实的 i18n、utils.js、ui.js、system.js、pipeline.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const NODES = [{ id: 1, name: 'build-01', nodeType: 'build' }, { id: 2, name: 'deploy-01', nodeType: 'deploy' }];
const PIPELINE = { id: 7, name: 'p', pipelineType: 'cd', status: 1, deployNodeId: 2, deployNodeName: 'deploy-01',
    steps: [{ stepTemplateId: 3, order: 1 }] };

async function stub(page, nodes) {
    await page.eval(`(() => {
        const cdType = Object.keys(stepTypeLabels()).find(k => !PIPELINE_CI_STEP_TYPE_KEYS.includes(k));
        pipelineStepDefCache = [{ id: 3, name: '部署', phase: 'cd', stepType: cdType, status: 1 }];
        window.pipelineStepDefCache = pipelineStepDefCache;
        window.loadPipelineStepDefs = () => Promise.resolve(pipelineStepDefCache);
        window.loadPipelines = () => {};
        window.passTemplateVarChecks = () => Promise.resolve(true);
        window.__toasts = [];
        window.__writes = [];
        window.notify = m => { window.__toasts.push(String(m)); };
        window.fetch = (url, opts) => {
            if (opts && opts.method && opts.method !== 'GET') {
                window.__writes.push({ url: String(url), body: JSON.parse(opts.body || 'null') });
                return Promise.resolve(new Response('{}'));
            }
            return Promise.resolve(new Response(String(url) === '/api/node/list' ? ${JSON.stringify(JSON.stringify(nodes || NODES))} : '[]'));
        };
        return true;
    })()`);
}

async function open(page, call, formId) {
    await page.eval(`(${call}, true)`);
    await page.waitFor(`!!document.getElementById('${formId}') && !isFilling(document.getElementById('${formId}'))
        && document.querySelectorAll('#modalContainer .pipeline-step-item').length === 1`);
}
const openEdit = (page, extra) => open(page, `showEditPipelineModal(${JSON.stringify(Object.assign({}, PIPELINE, extra))})`, 'editPipelineForm');

const save = page => page.eval(`(async () => { await confirmModal(); return { writes: window.__writes, toasts: window.__toasts }; })()`);
const FIELD = `(() => {
    const s = document.querySelector('#modalContainer [name="deployNodeId"]');
    return s ? { value: s.value, text: s.selectedOptions[0].textContent.trim(), item: s.closest('.form-item').textContent } : null;
})()`;

suite('流水线：部署节点不再必选', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建：不显示部署节点，有 CD 步骤也能保存', async page => {
        await stub(page);
        await open(page, 'showAddPipelineModal()', 'createPipelineForm');
        assert.strictEqual(await page.eval(FIELD), null);
        await page.eval(`(() => {
            const f = document.getElementById('createPipelineForm');
            f.querySelector('[name="name"]').value = 'new';
            f.querySelector('[name="pipelineType"]').value = 'cd';
            return true;
        })()`);
        const r = await save(page);
        assert.strictEqual(r.writes.length, 1, JSON.stringify(r.toasts));
        assert.strictEqual(r.writes[0].body.deployNodeId, null);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('编辑：没选过的不显示，直接保存仍为空', async page => {
        await stub(page);
        await openEdit(page, { deployNodeId: null, deployNodeName: null });
        assert.strictEqual(await page.eval(FIELD), null);
        const r = await save(page);
        assert.strictEqual(r.writes.length, 1, JSON.stringify(r.toasts));
        assert.strictEqual(r.writes[0].body.deployNodeId, null);
    });

    test('编辑：已选的继续显示并注明适用范围，不动照原值保存，也可以清空', async page => {
        await stub(page);
        await openEdit(page);
        const f = await page.eval(FIELD);
        assert.strictEqual(f.value, '2');
        assert.ok(f.item.includes('只对未设置连接方式的集群有效'), f.item);
        let r = await save(page);
        assert.strictEqual(r.writes[0].body.deployNodeId, 2);

        await stub(page);
        await openEdit(page);
        await page.eval(`(document.querySelector('#modalContainer [name="deployNodeId"]').value = '', true)`);
        r = await save(page);
        assert.strictEqual(r.writes.length, 1, JSON.stringify(r.toasts));
        assert.strictEqual(r.writes[0].body.deployNodeId, null);
    });

    test('编辑：原部署节点不在列表里时保留原值，不会悄悄清空', async page => {
        await stub(page, [NODES[0]]);
        await openEdit(page);
        const f = await page.eval(FIELD);
        assert.deepStrictEqual([f.value, f.text], ['2', 'deploy-01']);
        const r = await save(page);
        assert.strictEqual(r.writes[0].body.deployNodeId, 2);
    });

    test('模版列表：没有部署节点显示「按集群连接方式」，有的显示节点名', async page => {
        await stub(page);
        const chips = await page.eval(`(() => {
            document.body.insertAdjacentHTML('beforeend', '<table><tbody id="pipelineList"></tbody></table>');
            renderPipelineList([${JSON.stringify(PIPELINE)}, ${JSON.stringify(Object.assign({}, PIPELINE, { deployNodeId: null, deployNodeName: null }))}]);
            return Array.from(document.querySelectorAll('#pipelineList .pipeline-flow-cd .pipeline-flow-node')).map(e => e.textContent.trim());
        })()`);
        assert.deepStrictEqual(chips, ['deploy-01', '按集群连接方式']);
    });

    test('构建记录：原样显示执行位置，没有值时不显示成「本机」', async page => {
        const texts = await page.eval(`(() => {
            const box = document.createElement('div');
            const build = { jobId: 1, jobNumber: 1, stages: [], buildNodeDisplay: 'build-01' };
            box.innerHTML = renderPipelineStageViewHtml({ buildHistory: [
                Object.assign({}, build, { deployNodeDisplay: '直连 local-k8s' }),
                Object.assign({}, build, { deployNodeDisplay: 'deploy-01 (192.0.2.2)' }),
                build
            ] });
            return Array.from(box.querySelectorAll('.pipeline-build-nodes')).map(e => [e.textContent.replace(/\\s+/g, ' ').trim(), e.title]);
        })()`);
        assert.deepStrictEqual(texts.map(x => x[0]), [
            'CI 节点: build-01 / CD 执行位置: 直连 local-k8s',
            'CI 节点: build-01 / CD 执行位置: deploy-01 (192.0.2.2)',
            'CI 节点: build-01 / CD 执行位置: -'
        ]);
        assert.ok(texts[0][1].includes('CD 执行位置: 直连 local-k8s'));
    });
});
