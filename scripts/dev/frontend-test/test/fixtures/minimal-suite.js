'use strict';
/**
 * 自测用的最小 suite：打开一个不存在的路径（静态服务返回 404 页，load 事件照样触发），不依赖任何模块的 fixture。
 * 由 cleanup.test.js 在子进程里直接用 node 运行，不会被 run-frontend-tests.js 收集（文件名不是 *.test.js）。
 */
const { suite } = require('../../suite');

suite('测试框架自测：最小 suite', '/__frontend-test-self-test__/blank', ({ test }) => {
    test('页面能打开', async page => {
        await page.waitFor('document.readyState === "complete"');
    });
});
