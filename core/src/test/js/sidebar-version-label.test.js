'use strict';
/**
 * 侧栏底部版本文字：
 * - 企业版（/api/system/version 返回 edition=enterprise）按语言显示：中文「OpsFlow 企业版 v1.0.0」，英文「OpsFlow Enterprise v1.0.0」
 *   （英文不带 Edition：侧栏 208～240 宽、单行不折行，带上会被截断），不再直接用打包产品名 name（不随语言变）；
 * - 没有 edition 时仍是 name + ' v' + version；接口失败仍显示「OpsFlow」；
 * - 社区版（edition=community）仍隐藏 #appVersionText，由「OpsFlow 社区版 vX · AGPLv3 · 源码」代替。
 * fixture：fixtures/sidebar-version.html（真实的 i18n.js、source-notice.js、core.js、dashboard.js、style.css）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 换掉 /api/system/version 的应答（info 为 null 时返回 500），按语言调用 loadAppVersion，返回版本区的状态 */
async function render(page, info, locale) {
    return page.eval(`(async () => {
        ${locale === 'en' ? "setLocale('en');" : ''}
        const info = ${JSON.stringify(info)};
        window.fetch = url => String(url).startsWith('/api/system/version')
            ? Promise.resolve(info ? new Response(JSON.stringify(info), { status: 200 }) : new Response('{}', { status: 500 }))
            : new Promise(() => {});
        await loadAppVersion();
        const text = document.getElementById('appVersionText');
        const notice = document.getElementById('appSourceNotice');
        return {
            text: text.textContent,
            textHidden: text.hidden,
            notice: notice.textContent.replace(/\\s+/g, ' ').trim(),
            noticeHidden: notice.hidden
        };
    })()`);
}

const ENTERPRISE = { name: 'OpsFlow Enterprise', version: '1.0.0', edition: 'enterprise', buildTime: '2026-12-05T10:00:00Z' };

suite('侧栏版本文字：企业版按语言显示', '/__test__/core/sidebar-version.html', ({ test }) => {
    test('企业版中文：OpsFlow 企业版 v1.0.0', async page => {
        const state = await render(page, ENTERPRISE, 'zh');
        assert.deepStrictEqual({ text: state.text, textHidden: state.textHidden, noticeHidden: state.noticeHidden },
            { text: 'OpsFlow 企业版 v1.0.0', textHidden: false, noticeHidden: true });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('企业版英文：OpsFlow Enterprise v1.0.0', async page => {
        const state = await render(page, ENTERPRISE, 'en');
        assert.deepStrictEqual({ text: state.text, textHidden: state.textHidden, noticeHidden: state.noticeHidden },
            { text: 'OpsFlow Enterprise v1.0.0', textHidden: false, noticeHidden: true });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('企业版中英文：侧栏 208 / 232 / 240 三档宽度下版本文字都不截断（单行、不折行）', async page => {
        const rows = [];
        for (const locale of ['zh', 'en']) {
            await render(page, ENTERPRISE, locale);
            rows.push(...await page.eval(`(() => {
                const el = document.getElementById('appVersionText');
                const sidebar = document.querySelector('.sidebar');
                return [208, 232, 240].map(w => {
                    sidebar.style.width = w + 'px';
                    sidebar.style.flex = '0 0 ' + w + 'px';
                    return { locale: ${JSON.stringify(locale)}, sidebar: w, text: el.textContent, need: el.scrollWidth, have: el.clientWidth,
                        nowrap: getComputedStyle(el).whiteSpace === 'nowrap' };
                });
            })()`));
        }
        const cut = rows.filter(r => r.need > r.have || !r.nowrap);
        assert.deepStrictEqual(cut, [], JSON.stringify(rows));
    });

    test('没有 edition：仍是 name + v + 版本号', async page => {
        const state = await render(page, { name: 'OpsFlow Custom', version: '2.0.0' }, 'zh');
        assert.strictEqual(state.text, 'OpsFlow Custom v2.0.0');
        assert.strictEqual(state.textHidden, false);
    });

    test('接口失败：仍显示 OpsFlow', async page => {
        const state = await render(page, null, 'zh');
        assert.strictEqual(state.text, 'OpsFlow');
        assert.strictEqual(state.textHidden, false);
        assert.strictEqual(state.noticeHidden, true);
    });

    test('社区版：版本文字隐藏，源码提示行照旧', async page => {
        const state = await render(page, { name: 'OpsFlow', version: '1.0.0', edition: 'community' }, 'zh');
        assert.strictEqual(state.textHidden, true);
        assert.strictEqual(state.noticeHidden, false);
        assert.strictEqual(state.notice, 'OpsFlow 社区版 v1.0.0 · AGPLv3 · 源码');
    });
});
