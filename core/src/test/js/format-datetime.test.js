'use strict';
/**
 * 时间格式统一（E 组 E3，UE-10，S10）：中英文界面都显示 YYYY-MM-DD HH:mm:ss（24 小时制、带秒），只有日期时 YYYY-MM-DD。
 * - 后端 Date 字段的字符串（yyyy-MM-dd HH:mm:ss）、LocalDateTime 的 ISO 字符串（带 T、可能带毫秒）不做时区换算，原样按数字显示；
 * - 带时区（Z 或 +08:00）的值和时间戳按浏览器本地时间显示；
 * - 空值显示「-」，解析不了的值原样返回，不显示 Invalid Date。
 * fixture：fixtures/copy-i18n.html（真实的 i18n、utils.js 和站内信、运行实例用到的脚本）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 浏览器里按本地时间拼出期望值（带时区的输入用） */
const LOCAL = `(v => { const d = new Date(v); const p = n => String(n).padStart(2, '0');
    return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' + p(d.getHours()) + ':' + p(d.getMinutes()) + ':' + p(d.getSeconds()); })`;

suite('时间格式', '/__test__/core/copy-i18n.html', ({ test }) => {
    test('后端字符串、ISO 带 T、带毫秒：统一为 YYYY-MM-DD HH:mm:ss', async page => {
        const r = await page.eval(`['2026-12-03 17:47:40', '2026-12-03T17:47:40', '2026-12-03T17:47:40.123', '2026-12-03T07:05'].map(v => formatDateTime(v))`);
        assert.deepStrictEqual(r, ['2026-12-03 17:47:40', '2026-12-03 17:47:40', '2026-12-03 17:47:40', '2026-12-03 07:05:00']);
    });

    test('带时区和时间戳：按本地时间显示', async page => {
        const r = await page.eval(`(() => {
            const local = ${LOCAL};
            const ts = Date.parse('2026-12-03T16:13:19+08:00');
            return [formatDateTime('2026-12-03T08:13:19Z') === local('2026-12-03T08:13:19Z'),
                    formatDateTime('2026-12-03T16:13:19+08:00') === local(ts),
                    formatDateTime(ts) === local(ts),
                    formatDateTime(new Date(ts)) === local(ts)];
        })()`);
        assert.deepStrictEqual(r, [true, true, true, true]);
    });

    test('空值显示「-」，解析不了原样返回', async page => {
        const r = await page.eval(`[formatDateTime(null), formatDateTime(''), formatDateTime(undefined), formatDateTime('abc'), formatDateTime('2026-13-45 99:00:00')]`);
        assert.deepStrictEqual(r, ['-', '-', '-', 'abc', '2026-13-45 99:00:00']);
    });

    test('只要日期：YYYY-MM-DD；只有日期的输入也按日期显示', async page => {
        const r = await page.eval(`[formatDateTime('2026-12-03 17:47:40', { dateOnly: true }), formatDateTime('2026-12-03')]`);
        assert.deepStrictEqual(r, ['2026-12-03', '2026-12-03']);
    });

    test('英文界面格式相同；formatDate 也带秒', async page => {
        const r = await page.eval(`(setLocale('en'), [formatDateTime('2026-12-03T17:47:40'), formatDate('2026-12-03 17:47:40')])`);
        assert.deepStrictEqual(r, ['2026-12-03 17:47:40', '2026-12-03 17:47:40']);
    });

    test('站内信、运行实例不再各写一套：不用 toLocaleString', async page => {
        const src = await page.eval(`(() => ['/js/modules/inbox.js', '/js/modules/instances.js', '/js/utils.js'].map(u => {
            const xhr = new XMLHttpRequest(); xhr.open('GET', u, false); xhr.send(); return /toLocale(String|DateString|TimeString)/.test(xhr.responseText);
        }))()`);
        assert.deepStrictEqual(src, [false, false, false]);
    });
});
