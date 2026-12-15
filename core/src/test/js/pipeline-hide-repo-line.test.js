'use strict';
/**
 * 工作视图列表不再在服务名下面显示仓库地址：
 * - 列表行里没有 .pipeline-service-repo
 * - 悬停服务名（.pipeline-service-link 的 title）显示完整服务名和仓库地址，各占一行；没有仓库地址时只有服务名
 * - 表头为「服务」/「Service」
 * - 按仓库关键字搜索仍把关键字传给后端，后端返回的任务照常列出（搜索框提示后来改短为「服务、分支、用户…」，仓库照样能搜）
 * - shortenGitRepo 仍保留（二次开发可能在用）
 * fixture：fixtures/pipeline-run-button.html（真实的 i18n、core.js、utils.js、ui.js、pipeline.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const REPO = 'https://gitlab.example.com/shop/order-service.git';
const JOB = { id: 11, serviceId: 3, envId: 5, pipelineTemplateId: 8, taskName: 'order-dev', serviceName: 'order',
    envName: 'dev', branch: 'main', gitType: 'branch', gitRepo: REPO,
    editable: true, deletable: true, operable: true, building: false };
const NO_REPO = Object.assign({}, JOB, { id: 12, serviceName: 'pay', gitRepo: null });

/** 全部权限；/api/pipeline-run/jobs 按 keyword 过滤 jobs 并记下请求地址，其余 GET 返回 [] */
async function stub(page, jobs) {
    await page.eval(`(() => {
        window.canPipeline = () => true;
        window.hasPermission = () => true;
        window.canManagePipelineViews = () => true;
        window.__urls = [];
        const jobs = ${JSON.stringify(jobs)};
        window.fetch = url => {
            const u = String(url);
            window.__urls.push(u);
            if (u.startsWith('/api/pipeline-run/jobs')) {
                const kw = new URL(u, location.origin).searchParams.get('keyword') || '';
                const items = jobs.filter(j => !kw || [j.serviceName, j.gitRepo, j.branch, j.envName]
                    .some(v => String(v || '').includes(kw)));
                return Promise.resolve(new Response(JSON.stringify({ items, total: items.length, page: 1, totalPages: 1 }), { status: 200 }));
            }
            return Promise.resolve(new Response('[]', { status: 200 }));
        };
        return true;
    })()`);
}

const render = (page, jobs) => page.eval(`(() => {
    renderPipelineJobsTable({ items: ${JSON.stringify(jobs)}, total: ${jobs.length}, page: 1, totalPages: 1 }, document.getElementById('pipelineJobsView'));
    return true;
})()`);

const rowInfo = (page, id) => page.eval(`(() => {
    const tr = document.querySelector('#pipelineJobsView tr[data-job-id="${id}"]');
    if (!tr) return null;
    const link = tr.querySelector('.pipeline-service-link');
    return {
        repoLines: tr.querySelectorAll('.pipeline-service-repo').length,
        name: link.textContent.trim(),
        hasTitle: link.hasAttribute('title'),
        title: link.getAttribute('title'),
        cellText: tr.querySelector('.pipeline-col-service').textContent.trim()
    };
})()`);

const header = page => page.eval(`document.querySelectorAll('#pipelineJobsView thead th:not(.pipeline-col-drag)')[1].textContent.trim()`);
const settle = (page, ms) => page.eval(`new Promise(r => setTimeout(() => r(true), ${ms}))`);

suite('工作视图列表：仓库地址改为悬停服务名显示', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('列表行没有仓库地址那一行，服务名链接的 title 是服务名和完整仓库地址', async page => {
        await stub(page, [JOB]);
        await render(page, [JOB]);
        assert.deepStrictEqual(await rowInfo(page, 11), {
            repoLines: 0, name: 'order', hasTitle: true, title: 'order\n' + REPO, cellText: 'order'
        });
    });

    test('仓库地址按 HTML 转义写进 title，原样显示', async page => {
        const odd = Object.assign({}, JOB, { gitRepo: 'git@host:"a"/<b>&c.git' });
        await stub(page, [odd]);
        await render(page, [odd]);
        const info = await rowInfo(page, 11);
        assert.strictEqual(info.title, 'order\ngit@host:"a"/<b>&c.git');
        assert.strictEqual(info.repoLines, 0);
    });

    test('没有仓库地址：title 只有服务名，也不显示占位「-」', async page => {
        await stub(page, [NO_REPO]);
        await render(page, [NO_REPO]);
        assert.deepStrictEqual(await rowInfo(page, 12), {
            repoLines: 0, name: 'pay', hasTitle: true, title: 'pay', cellText: 'pay'
        });
    });

    test('表头是「服务」，英文为「Service」', async page => {
        await stub(page, [JOB]);
        await render(page, [JOB]);
        assert.strictEqual(await header(page), '服务');
        await page.eval(`(setLocale('en'), true)`);
        await render(page, [JOB]);
        assert.strictEqual(await header(page), 'Service');
        await page.eval(`(setLocale('zh'), true)`);
    });

    test('按仓库关键字搜索：关键字传给后端，筛出的任务照常列出；提示改短后仓库照样能搜', async page => {
        await stub(page, [JOB, NO_REPO]);
        await page.eval(`(() => {
            const input = document.createElement('input');
            input.id = 'pipelineSearchInput';
            document.body.prepend(input);
            input.value = 'shop/order-service';
            applyPipelineJobFilters();
            return true;
        })()`);
        await settle(page, 450);
        const urls = await page.eval(`window.__urls.filter(u => u.startsWith('/api/pipeline-run/jobs'))`);
        assert.ok(urls.length >= 1, '应请求任务列表');
        assert.strictEqual(new URL(urls[urls.length - 1], 'http://x').searchParams.get('keyword'), 'shop/order-service');
        assert.ok(await rowInfo(page, 11), '仓库匹配的任务应列出');
        assert.strictEqual(await rowInfo(page, 12), null);
        assert.strictEqual((await rowInfo(page, 11)).title, 'order\n' + REPO);
        assert.strictEqual(await page.eval(`t('pipeline.page.searchPlaceholder')`), '服务、分支、用户…');
        await page.eval(`(setLocale('en'), true)`);
        const en = await page.eval(`t('pipeline.page.searchPlaceholder')`);
        await page.eval(`(setLocale('zh'), true)`);
        assert.strictEqual(en, 'Service, branch, user…');
    });

    test('shortenGitRepo 仍可用（二次开发可能在用）', async page => {
        assert.strictEqual(await page.eval(`shortenGitRepo(${JSON.stringify(REPO)})`), 'gitlab.example.com/shop/order-service');
    });
});
