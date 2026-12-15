'use strict';
/**
 * 界面文案走 i18n（E 组 E1）：工作视图不再写死 Run / Running... / tag/branch（UE-07、UF-43），
 * 阶段日志的状态要翻译（UE-09），语言固定在本页（UE-05），两步验证账号名只转义一次（UF-33）。
 * fixture：fixtures/copy-i18n.html（真实的 i18n、core.js、utils.js、ui.js、pipeline.js、services.js、statistics.js、two-factor.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 以有运行权限的用户身份取 Run 按钮文案 */
function runLabel(page, job) {
    return page.eval(`(() => {
        currentUser = { authenticated: true, permissions: ['pipeline:view', 'pipeline:run'] };
        return getPipelineRunButtonLabel(${JSON.stringify(job)});
    })()`);
}

/** 渲染一页 Job 列表后的表头文字 */
function tableHeaders(page) {
    return page.eval(`(() => {
        currentUser = { authenticated: true, permissions: ['pipeline:view', 'pipeline:run'] };
        const box = document.getElementById('pipelineJobsView');
        renderPipelineJobsTable({ items: [{ id: 1, serviceName: 'demo', envName: 'dev', gitRef: 'main', status: 'SUCCESS', stages: [] }], total: 1, page: 1, size: 20 }, box);
        return Array.from(box.querySelectorAll('thead th')).map(th => th.textContent.trim());
    })()`);
}

suite('文案 i18n：工作视图、阶段日志、语言、两步验证', '/__test__/core/copy-i18n.html', ({ test }) => {
    test('UE-07：Run 按钮中文显示「运行」，运行中显示「运行中...」', async page => {
        assert.strictEqual(await runLabel(page, { id: 1, status: 'SUCCESS' }), '运行');
        assert.strictEqual(await runLabel(page, { id: 1, building: true }), '运行中...');
    });

    test('UE-07：英文仍是 Run / Running...', async page => {
        await page.eval(`(setLocale('en'), true)`);
        assert.strictEqual(await runLabel(page, { id: 1, status: 'SUCCESS' }), 'Run');
        assert.strictEqual(await runLabel(page, { id: 1, building: true }), 'Running...');
    });

    test('UE-07：列表表头不再出现 tag/branch', async page => {
        const headers = await tableHeaders(page);
        assert.ok(!headers.includes('tag/branch'), headers.join(' | '));
        assert.ok(headers.includes('分支 / Tag'), headers.join(' | '));
    });

    test('UF-43：切换分支 / Tag 后，标签带标准必填星号，不是字面的「 *」', async page => {
        const label = await page.eval(`(async () => {
            document.body.insertAdjacentHTML('beforeend',
                '<select id="pipelineTaskGitTypeSelect"><option value="tag" selected>tag</option></select>'
                + '<label id="pipelineTaskRefLabel"></label><small id="pipelineTaskRefHint"></small>'
                + '<select id="pipelineTaskBranchSelect"></select>');
            await loadServiceBranches(null, null, { requireService: false });
            const el = document.getElementById('pipelineTaskRefLabel');
            return { text: el.textContent, marks: el.querySelectorAll('.required-mark').length };
        })()`);
        assert.deepStrictEqual(label, { text: 'Git Tag*', marks: 1 });
    });

    test('UF-43：服务类型 lib 有中文名', async page => {
        const label = await page.eval(`SERVICE_TYPE_OPTIONS.find(o => o.value === 'lib').label`);
        assert.strictEqual(label, '依赖库');
    });

    test('UE-09：阶段日志弹窗里的状态翻译成中文', async page => {
        const meta = await page.eval(`(async () => {
            window.fetch = url => String(url).indexOf('/stage/') >= 0
                ? Promise.resolve({ ok: true, json: () => Promise.resolve({ status: 'SUCCESS', running: false, eof: true, log: 'ok', nextOffset: 2, size: 2 }) })
                : new Promise(() => {});
            showPipelineStageLog('1', '2', 'build');
            for (let i = 0; i < 50; i++) {
                const el = document.getElementById('pipelineStageLogMeta');
                if (el && el.textContent.includes(t('common.status'))) return el.textContent;
                await new Promise(r => setTimeout(r, 20));
            }
            return null;
        })()`);
        assert.ok(meta && meta.includes('成功'), String(meta));
        assert.ok(!meta.includes('SUCCESS'), meta);
    });

    test('UE-09：公共状态函数覆盖构建和阶段的状态值，未知值原样返回', async page => {
        const texts = await page.eval(`['SUCCESS', 'FAILURE', 'BUILDING', 'DEPLOYING', 'IN_PROGRESS', 'PENDING', 'WHATEVER'].map(formatBuildStatus)`);
        assert.deepStrictEqual(texts, ['成功', '失败', '构建中', '部署中', '运行中', '等待中', 'WHATEVER']);
    });

    test('UE-09：工作台「运行中流水线」的副标题走 i18n，不写死 BUILDING / DEPLOYING', async page => {
        const html = await page.eval(`(() => {
            const xhr = new XMLHttpRequest();
            xhr.open('GET', '/dashboard.html', false);
            xhr.send();
            const doc = new DOMParser().parseFromString(xhr.responseText, 'text/html');
            const hint = doc.querySelector('#kpiRunningJobs .overview-kpi-hint');
            return { i18n: hint.getAttribute('data-i18n'), text: hint.textContent.trim() };
        })()`);
        assert.strictEqual(html.i18n, 'statistics.kpi.runningHint');
        assert.strictEqual(await page.eval(`t('statistics.kpi.runningHint')`), '构建中 / 部署中');
    });

    test('UE-05：别的标签页改了 localStorage 里的语言，本页文案不跟着变', async page => {
        const result = await page.eval(`(() => {
            const before = t('common.close');
            localStorage.setItem('opsflow.locale', 'en');
            const after = t('common.close');
            setLocale('en');
            const switched = t('common.close');
            return { before, after, switched, locale: getLocale() };
        })()`);
        assert.deepStrictEqual(result, { before: '关闭', after: '关闭', switched: 'Close', locale: 'en' });
    });

    test('UF-33：两步验证手动输入的账号名只转义一次', async page => {
        const label = await page.eval(`(() => {
            Object.assign(tfState, { view: 'scan', account: "a&b'c", secret: 'ABCDEFGH', manualOpen: true });
            const box = document.createElement('div');
            box.innerHTML = renderTfBody();
            return box.querySelector('.tf-manual .tf-label').textContent;
        })()`);
        assert.ok(label.includes("a&b'c"), label);
        assert.ok(!label.includes('&amp;') && !label.includes('&#39;'), label);
    });
});
