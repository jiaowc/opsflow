'use strict';
/**
 * 编辑表单时，当前值对应的关联项已停用或已不存在：下拉框要保留原值并标注，不能悄悄换成第一项或空项。
 * fixture：fixtures/edit-forms.html（真实的 i18n、core.js、utils.js、ui.js 和流水线、服务、钥匙串、步骤定义、系统模块）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 按 URL 前缀应答 GET；没登记的一直挂起 */
async function stub(page, routes) {
    await page.eval(`(() => {
        const routes = ${JSON.stringify(routes)};
        window.notify = () => {};
        window.fetch = (url) => {
            const u = String(url);
            const key = Object.keys(routes).find(k => u === k || u.startsWith(k + '?'));
            if (!key) return new Promise(() => {});
            return Promise.resolve(new Response(JSON.stringify(routes[key]), { status: 200 }));
        };
        return true;
    })()`);
}

/** 下拉框当前选中项的值和文字 */
const selected = (page, selector) => page.eval(`(() => {
    const s = document.querySelector(${JSON.stringify(selector)});
    const o = s && s.options[s.selectedIndex];
    return o ? { value: s.value, text: o.textContent.trim() } : null;
})()`);

suite('编辑表单保留已停用或已不存在的关联项', '/__test__/core/edit-forms.html', ({ test }) => {
    test('公共函数 keepSelectValue：值为空、值已存在时不补；不在选项里时补一项并选中', async page => {
        const result = await page.eval(`(() => {
            document.body.insertAdjacentHTML('beforeend', '<select id="k"><option value="">请选择</option><option value="1">a</option></select>');
            const s = document.getElementById('k');
            const r = [];
            r.push(keepSelectValue(s, '', 'x'), s.options.length);
            r.push(keepSelectValue(s, 1, 'x'), s.value, s.options.length);
            r.push(keepSelectValue(s, 9, t('common.optionDisabled', { name: '旧<b>' }), 'disabled'), s.value, s.options.length,
                s.options[s.selectedIndex].textContent, s.options[s.selectedIndex].dataset.keptState);
            r.push(keepSelectValue(s, 9, 'again'), s.options.length);
            return r;
        })()`);
        assert.deepStrictEqual(result, [false, 2, false, '1', 2, true, '9', 3, '旧<b>（已停用）', 'disabled', false, 3]);
    });

    test('编辑流水线任务：模版已停用时仍选中原模版并标「已停用」，原分支已不存在时仍选中原分支', async page => {
        await stub(page, {
            '/api/pipeline-run/9': { id: 9, envId: 3, serviceId: 5, pipelineTemplateId: 2, branch: 'feature-x', gitType: 'branch', editable: true },
            '/api/pipeline/list': [
                { id: 1, name: 'ci-a', status: 1, pipelineType: 'ci' },
                { id: 2, name: 'ci-old', status: 0, pipelineType: 'ci' }
            ],
            '/api/build/envs': [{ id: 3, name: 'test' }],
            '/api/build/service/5/branches': ['main', 'dev']
        });
        await page.eval(`(() => {
            window.getServicesList = () => Promise.resolve([{ id: 5, name: 'svc-a', code: 'svc-a', gitRepo: 'g' }]);
            showEditPipelineTaskModal(9);
            return true;
        })()`);
        await page.waitFor(`(() => { const b = document.getElementById('pipelineTaskBranchSelect'); return b && !b.disabled && b.options.length > 1; })()`);
        assert.deepStrictEqual(await selected(page, '#editPipelineTaskForm [name="pipelineTemplateId"]'), { value: '2', text: 'ci-old（已停用）' });
        assert.deepStrictEqual(await selected(page, '#pipelineTaskBranchSelect'), { value: 'feature-x', text: 'feature-x（已不存在）' });
    });

    test('流水线列表的分支单元格：原分支已不存在时显示原分支，不是空白', async page => {
        await stub(page, { '/api/build/service/5/branches': ['main', 'dev'] });
        const result = await page.eval(`(async () => {
            document.body.insertAdjacentHTML('beforeend', '<select id="cellRef"></select>');
            const s = document.getElementById('cellRef');
            await populatePipelineListGitRefSelect(s, 5, 'branch', 'feature-x', true);
            const o = s.options[s.selectedIndex];
            return { value: s.value, text: o ? o.textContent.trim() : null };
        })()`);
        assert.deepStrictEqual(result, { value: 'feature-x', text: 'feature-x（已不存在）' });
    });

    test('步骤定义关联的模板已停用或已不存在：保留原值并标注', async page => {
        await stub(page, {
            '/api/pipeline-template/list': [
                { id: 20, name: 'df-a', status: 1 },
                { id: 21, name: 'df-old', status: 0 }
            ]
        });
        const result = await page.eval(`(async () => {
            const list = await loadStepTemplates('dockerfile', true);
            const pick = id => {
                const s = document.createElement('select');
                s.innerHTML = renderTemplateSelectOptions(list, id, '请选择');
                return { value: s.value, text: s.options[s.selectedIndex].textContent.trim() };
            };
            return [pick(21), pick(99), pick(20)];
        })()`);
        assert.deepStrictEqual(result, [
            { value: '21', text: 'df-old（已停用）' },
            { value: '99', text: '#99（已不存在）' },
            { value: '20', text: 'df-a' }
        ]);
    });

    test('服务的 Git 组件已停用：仍选中原组件并标「已停用」', async page => {
        await stub(page, {
            '/api/component/options': [
                { id: 7, name: 'gl', type: 'gitlab', status: 1 },
                { id: 8, name: 'gl-old', type: 'gitlab', status: 0 }
            ]
        });
        await page.eval(`(async () => {
            document.body.insertAdjacentHTML('beforeend', '<select id="serviceComponentSelect"></select>');
            await initServiceGitForm({ componentId: 8 });
            return true;
        })()`);
        assert.deepStrictEqual(await selected(page, '#serviceComponentSelect'), { value: '8', text: 'gl-old (GitLab)（已停用）' });
    });

    test('组件关联的钥匙串已停用：仍选中原钥匙串，不落到「手动填写」', async page => {
        await stub(page, {
            '/api/credential/list': [
                { id: 10, name: 'tok', credentialType: 'token', status: 1 },
                { id: 11, name: 'tok-old', credentialType: 'token', status: 0 }
            ]
        });
        const result = await page.eval(`(async () => {
            document.body.insertAdjacentHTML('beforeend', buildComponentCredentialField({ credentialId: 11 }));
            await initComponentCredentialSelect('gitlab', 11);
            const s = document.getElementById('componentCredentialSelect');
            return { value: s.value, text: s.options[s.selectedIndex].textContent.trim(),
                manualHidden: document.getElementById('componentManualAuthSection').style.display === 'none' };
        })()`);
        assert.strictEqual(result.value, '11');
        assert.ok(result.text.startsWith('tok-old') && result.text.endsWith('（已停用）'), result.text);
        assert.strictEqual(result.manualHidden, true);
    });

    test('组件类型不在列表里：保留原类型，不换成 GitLab', async page => {
        const result = await page.eval(`(() => {
            const s = document.createElement('select');
            s.innerHTML = componentTypeOptionsHtml('jenkins');
            const known = document.createElement('select');
            known.innerHTML = componentTypeOptionsHtml('harbor');
            return [s.value, known.value, known.options.length];
        })()`);
        assert.deepStrictEqual(result, ['jenkins', 'harbor', 9]);
    });

    test('对照：当前值都启用、都在列表里时，下拉框和原来一样', async page => {
        await stub(page, { '/api/component/options': [{ id: 7, name: 'gl', type: 'gitlab', status: 1 }] });
        await page.eval(`(async () => {
            document.body.insertAdjacentHTML('beforeend', '<select id="serviceComponentSelect"></select>');
            await initServiceGitForm({ componentId: 7 });
            return true;
        })()`);
        assert.deepStrictEqual(await selected(page, '#serviceComponentSelect'), { value: '7', text: 'gl (GitLab)' });
        assert.strictEqual(await page.eval(`document.querySelectorAll('#serviceComponentSelect [data-kept-state]').length`), 0);
        assert.deepStrictEqual(page.errors(), []);
    });
});
