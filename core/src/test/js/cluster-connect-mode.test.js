'use strict';
/**
 * 集群的「连接方式」：直连 / 通过代理节点 / 未设置（升级前的老集群，沿用流水线的部署节点）。
 * - 新建默认直连；选「通过代理节点」才出现必填的「代理节点」，只列部署节点，没有可选节点时提示去新建；
 * - 编辑未设置的老集群：保持「未设置」，直接保存不带 connectMode（后端不改）；已设置过的没有「未设置」选项；
 * - 代理节点已不存在：标注出来，不重选不能保存；节点列表取不到时照原值提交，不悄悄换掉；
 * - 列表多一列「连接方式」，加载中、空列表、出错三种状态的 colspan 和表头列数一致；
 * - 检测弹窗默认选中当前连接方式对应的位置；在 OpsFlow 本机检测不通过时提示可改用代理节点。
 * fixture：fixtures/delete-reject.html（真实的 i18n、utils.js、ui.js、clusters.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const NODES = [
    { id: 1, name: 'build-01', host: '192.0.2.1', nodeType: 'build' },
    { id: 2, name: 'deploy-01', host: '192.0.2.2', nodeType: 'deploy' },
    { id: 3, name: 'deploy-02', host: '192.0.2.3', nodeType: 'deploy' }
];
const CLUSTER = { id: 7, name: 'prod-k8s', server: 'https://k8s.example.com', credentialId: null, status: 1,
    connectMode: null, proxyNodeId: null, proxyNodeName: null };
const cluster = extra => Object.assign({}, CLUSTER, extra);

/** options：nodes 节点列表；cluster 详情；list 集群列表；listStatus 列表接口状态码；test / testStatus 检测接口应答 */
async function stub(page, options) {
    const o = Object.assign({ nodes: NODES, cluster: CLUSTER, list: [], listStatus: 200, test: {}, testStatus: 200 }, options);
    await page.eval(`(() => {
        const o = ${JSON.stringify(o)};
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.hasPermission = () => true;
        mockNodes = [];
        window.__toasts = [];
        window.__writes = [];
        window.notify = m => { window.__toasts.push(String(m)); };
        window.loadEnvironments = () => Promise.resolve();
        const json = (body, status) => Promise.resolve(new Response(JSON.stringify(body), { status: status || 200 }));
        window.fetch = (url, opts) => {
            const u = String(url);
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') {
                window.__writes.push({ method, url: u, body: JSON.parse(opts.body || 'null') });
                return u.endsWith('/test') ? json(o.test, o.testStatus) : json({ id: 7 });
            }
            if (u === '/api/node/list') return json(o.nodes);
            if (u === '/api/cluster/7') return json(o.cluster);
            if (u === '/api/cluster/list') return json(o.list, o.listStatus);
            return json([]);
        };
        document.getElementById('modalContainer').innerHTML = '';
        if (!document.getElementById('clusterList')) {
            document.body.insertAdjacentHTML('beforeend', '<table class="data-table"><tbody id="clusterList"></tbody></table>');
        }
        return true;
    })()`);
}

const open = (page, call) => page.eval(`(async () => { await ${call}; await new Promise(r => setTimeout(r, 100)); return true; })()`);
const openCreate = async page => {
    await open(page, 'showCreateClusterModal()');
    await page.eval(`(document.querySelector('#createClusterForm [name="name"]').value = 'c1', true)`);
};
const openEdit = page => open(page, 'editCluster(7)');

/** 连接方式、代理节点两项现在的样子 */
const STATE = `(() => {
    const mode = document.querySelector('#modalContainer [name="connectMode"]');
    const proxy = document.querySelector('#modalContainer [name="proxyNodeId"]');
    const item = proxy.closest('.form-item');
    const shown = item.offsetParent !== null;
    return {
        modes: Array.from(mode.options).map(o => o.textContent.trim()), mode: mode.value,
        modeText: mode.selectedOptions[0].textContent.trim(),
        proxyShown: shown, proxyRequired: proxy.required,
        nodes: Array.from(proxy.options).filter(o => o.value).map(o => o.value),
        proxy: proxy.value, proxyText: proxy.selectedOptions[0] ? proxy.selectedOptions[0].textContent.trim() : '',
        noNodeHint: shown && item.textContent.includes('节点管理')
    };
})()`;

const choose = (page, name, value) => page.eval(`(() => {
    const el = document.querySelector('#modalContainer [name="${name}"]');
    el.value = ${JSON.stringify(value)};
    el.dispatchEvent(new Event('change', { bubbles: true }));
    return true;
})()`);

const save = page => page.eval(`(async () => {
    await confirmModal();
    const bad = document.querySelector('#modalContainer .form-item.is-invalid');
    return { writes: window.__writes, open: !!document.querySelector('#modalContainer form'),
        invalid: bad ? bad.querySelector('.field-error').textContent : '' };
})()`);

suite('集群：连接方式', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建：默认直连，不显示代理节点，保存带 direct', async page => {
        await stub(page);
        await openCreate(page);
        const s = await page.eval(STATE);
        assert.deepStrictEqual(s.modes, ['直连', '通过代理节点']);
        assert.strictEqual(s.mode, 'direct');
        assert.strictEqual(s.proxyShown, false);
        const r = await save(page);
        assert.strictEqual(r.writes.length, 1);
        assert.strictEqual(r.writes[0].body.connectMode, 'direct');
        assert.strictEqual(r.writes[0].body.proxyNodeId, null);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('新建：通过代理节点时代理节点必填，只列部署节点', async page => {
        await stub(page);
        await openCreate(page);
        await choose(page, 'connectMode', 'proxy');
        const s = await page.eval(STATE);
        assert.strictEqual(s.proxyShown, true);
        assert.strictEqual(s.proxyRequired, true);
        assert.deepStrictEqual(s.nodes, ['2', '3']);
        assert.strictEqual(s.proxy, '');
        assert.strictEqual(s.noNodeHint, false);

        let r = await save(page);
        assert.deepStrictEqual(r.writes, []);
        assert.strictEqual(r.open, true);
        assert.strictEqual(r.invalid, '请选择代理节点');

        await choose(page, 'proxyNodeId', '3');
        r = await save(page);
        assert.strictEqual(r.writes[0].body.connectMode, 'proxy');
        assert.strictEqual(r.writes[0].body.proxyNodeId, 3);
    });

    test('选了代理节点再改回直连：不带代理节点', async page => {
        await stub(page);
        await openCreate(page);
        await choose(page, 'connectMode', 'proxy');
        await choose(page, 'proxyNodeId', '2');
        await choose(page, 'connectMode', 'direct');
        assert.strictEqual((await page.eval(STATE)).proxyShown, false);
        const r = await save(page);
        assert.strictEqual(r.writes[0].body.connectMode, 'direct');
        assert.strictEqual(r.writes[0].body.proxyNodeId, null);
    });

    test('没有部署节点：提示先到节点管理新建', async page => {
        await stub(page, { nodes: [NODES[0]] });
        await openCreate(page);
        await choose(page, 'connectMode', 'proxy');
        const s = await page.eval(STATE);
        assert.deepStrictEqual(s.nodes, []);
        assert.strictEqual(s.noNodeHint, true);
    });

    test('编辑未设置的老集群：保持未设置，直接保存不带 connectMode；改成直连后带 direct', async page => {
        await stub(page);
        await openEdit(page);
        const s = await page.eval(STATE);
        assert.deepStrictEqual(s.modes, ['未设置（沿用流水线的部署节点）', '直连', '通过代理节点']);
        assert.strictEqual(s.modeText, '未设置（沿用流水线的部署节点）');
        assert.strictEqual(s.proxyShown, false);
        let r = await save(page);
        assert.strictEqual(r.writes.length, 1);
        assert.strictEqual('connectMode' in r.writes[0].body, false);
        assert.strictEqual('proxyNodeId' in r.writes[0].body, false);

        await stub(page);
        await openEdit(page);
        await choose(page, 'connectMode', 'direct');
        r = await save(page);
        assert.strictEqual(r.writes[0].body.connectMode, 'direct');
    });

    test('编辑已设置的集群：回填连接方式和代理节点，没有「未设置」选项', async page => {
        await stub(page, { cluster: cluster({ connectMode: 'proxy', proxyNodeId: 3, proxyNodeName: 'deploy-02' }) });
        await openEdit(page);
        let s = await page.eval(STATE);
        assert.deepStrictEqual(s.modes, ['直连', '通过代理节点']);
        assert.deepStrictEqual([s.mode, s.proxy, s.proxyShown], ['proxy', '3', true]);
        const r = await save(page);
        assert.deepStrictEqual([r.writes[0].body.connectMode, r.writes[0].body.proxyNodeId], ['proxy', 3]);

        await stub(page, { cluster: cluster({ connectMode: 'direct' }) });
        await openEdit(page);
        s = await page.eval(STATE);
        assert.deepStrictEqual(s.modes, ['直连', '通过代理节点']);
        assert.strictEqual(s.mode, 'direct');
    });

    test('编辑：代理节点已不存在时标注出来，不重选不能保存', async page => {
        await stub(page, { cluster: cluster({ connectMode: 'proxy', proxyNodeId: 9 }) });
        await openEdit(page);
        assert.match((await page.eval(STATE)).proxyText, /已不存在/);
        let r = await save(page);
        assert.deepStrictEqual(r.writes, []);
        assert.strictEqual(r.invalid, '请选择代理节点');
        await choose(page, 'proxyNodeId', '2');
        r = await save(page);
        assert.strictEqual(r.writes[0].body.proxyNodeId, 2);
    });

    test('编辑：节点列表取不到时保留原代理节点，照原值提交', async page => {
        await stub(page, { nodes: [], cluster: cluster({ connectMode: 'proxy', proxyNodeId: 3, proxyNodeName: 'deploy-02' }) });
        await openEdit(page);
        const s = await page.eval(STATE);
        assert.deepStrictEqual([s.proxy, s.proxyText], ['3', 'deploy-02']);
        const r = await save(page);
        assert.strictEqual(r.writes[0].body.proxyNodeId, 3);
    });

    test('列表：显示直连、代理节点名、未设置，代理节点已不存在时标红；内容转义', async page => {
        await stub(page, { list: [
            cluster({ id: 1, name: 'a', connectMode: 'direct' }),
            cluster({ id: 2, name: 'b', connectMode: 'proxy', proxyNodeId: 3, proxyNodeName: '<b>deploy-02</b>' }),
            cluster({ id: 3, name: 'c' }),
            cluster({ id: 4, name: 'd', connectMode: 'proxy', proxyNodeId: 9 })
        ] });
        await open(page, 'loadClusters()');
        assert.deepStrictEqual(await page.eval(`Array.from(document.querySelectorAll('#clusterList [data-col="connect-mode"]')).map(td => td.textContent.trim())`),
            ['直连', '<b>deploy-02</b>', '未设置（沿用流水线）', '代理节点已不存在']);
    });

    test('列表：表头有「连接方式」，加载中、空列表、出错的 colspan 和表头列数一致', async page => {
        await stub(page);
        const head = await page.eval(`(async () => {
            const html = await new Promise((resolve, reject) => {
                const x = new XMLHttpRequest();
                x.open('GET', '/dashboard.html'); x.onload = () => resolve(x.responseText); x.onerror = reject; x.send();
            });
            const body = new DOMParser().parseFromString(html, 'text/html').getElementById('clusterList');
            return { ths: Array.from(body.closest('table').querySelectorAll('th')).map(th => th.textContent.trim()),
                colspan: body.querySelector('td').colSpan };
        })()`);
        assert.ok(head.ths.includes('连接方式'), head.ths.join());
        const n = head.ths.length;
        assert.strictEqual(head.colspan, n);
        const colspan = `document.querySelector('#clusterList td').colSpan`;
        assert.strictEqual(await page.eval(`(() => { loadClusters(); return ${colspan}; })()`), n);
        await open(page, 'loadClusters()');
        assert.strictEqual(await page.eval(colspan), n);
        await stub(page, { listStatus: 500 });
        await open(page, 'loadClusters()');
        assert.strictEqual(await page.eval(colspan), n);
        await stub(page, { list: [CLUSTER] });
        await open(page, 'loadClusters()');
        assert.strictEqual(await page.eval(`document.querySelectorAll('#clusterList tr:first-child > td').length`), n);
    });

    /** 从列表点「检测」，返回默认选中项；run 为 true 时再点「开始检测」，返回请求体和结果区文字 */
    const openTest = async (page, row, options) => {
        await stub(page, Object.assign({ list: [row] }, options));
        await open(page, 'loadClusters()');
        await page.eval(`(document.querySelector('.cluster-test-btn').click(), true)`);
        await page.waitFor(`!!document.getElementById('clusterTestStartBtn') && !!document.getElementById('clusterTestStartBtn').onclick`);
        return page.eval(`(() => { const s = document.getElementById('clusterTestProxyNode');
            return { value: s.value, text: s.selectedOptions[0].textContent.trim() }; })()`);
    };
    const runTest = page => page.eval(`(async () => {
        await document.getElementById('clusterTestStartBtn').onclick();
        return { body: window.__writes[0].body, text: document.getElementById('clusterTestResultBox').textContent };
    })()`);
    const FAILED = { passed: false, summary: '未通过', items: [], proxyNodeName: '本机' };

    test('检测：代理的集群默认选中代理节点，直连和未设置默认 OpsFlow 本机', async page => {
        const proxy = await openTest(page, cluster({ connectMode: 'proxy', proxyNodeId: 3, proxyNodeName: 'deploy-02' }));
        assert.strictEqual(proxy.value, '3');
        assert.deepStrictEqual(await openTest(page, cluster({ connectMode: 'direct' })), { value: '', text: 'OpsFlow 本机' });
        assert.deepStrictEqual(await openTest(page, CLUSTER), { value: '', text: 'OpsFlow 本机' });
    });

    test('检测：代理节点不在列表里也按原节点检测，不悄悄换成本机', async page => {
        assert.strictEqual((await openTest(page, cluster({ connectMode: 'proxy', proxyNodeId: 9 }))).value, '9');
        assert.deepStrictEqual((await runTest(page)).body, { nodeId: 9 });
    });

    test('检测：本机不通过时提示改用代理节点；走节点不通过、检测通过都不提示', async page => {
        const HINT = '通过代理节点';
        await openTest(page, cluster({ connectMode: 'direct' }), { test: FAILED });
        const direct = await runTest(page);
        assert.deepStrictEqual(direct.body, {});
        assert.ok(direct.text.includes(HINT), direct.text);

        await openTest(page, cluster({ connectMode: 'proxy', proxyNodeId: 3, proxyNodeName: 'deploy-02' }), { test: FAILED });
        assert.ok(!(await runTest(page)).text.includes(HINT));

        await openTest(page, cluster({ connectMode: 'direct' }), { test: { passed: true, items: [] } });
        assert.ok(!(await runTest(page)).text.includes(HINT));
    });

    test('英文界面：连接方式的文案都有英文', async page => {
        await stub(page, { nodes: [] });
        await page.eval(`(OpsFlowI18n.setLocale('en'), true)`);
        await openEdit(page);
        await choose(page, 'connectMode', 'proxy');
        const text = await page.eval(`(() => {
            const form = document.getElementById('editClusterForm');
            return ['connectMode', 'proxyNodeId'].map(n => form.querySelector('[name="' + n + '"]').closest('.form-item').textContent).join(' ');
        })()`);
        assert.doesNotMatch(text, /[\u4e00-\u9fff]|clusters\./);
    });
});
