'use strict';
/**
 * 左侧菜单：「流水线配置」改名「CI/CD 配置」；「视图管理」先从它的页签里拆出来，现在又并进了「工作视图」
 * （页签栏的「管理视图」弹窗，见 pipeline-view-manager.test.js），侧栏不再有这一项。
 * - 社区版：用户管理后面直接是「系统设置」分组；
 * - 扩展（企业版操作审计 AuditUiExtension）按 after("users") 插入时排在用户管理后面，后面也没有视图管理；
 * - /pipeline-config 照常打开；旧入口 /pipeline-config#pipeline-view 的跳转见 pipeline-view-manager.test.js。
 * fixture：fixtures/menu-nav.html（真实的 dashboard.html 结构、routes.js、core.js、ui-extensions.js、pipeline.js、system.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 主菜单（不含「系统设置」分组）的页面顺序 */
const TOP_LEVEL = `Array.from(document.querySelectorAll('.sidebar .menu-section > .menu-item')).map(a => a.dataset.section)`;

suite('菜单：CI/CD 配置', '/__test__/core/menu-nav.html', ({ test }) => {
    test('「系统设置」第一项叫「CI/CD 配置」，页面标题、副标题同步，副标题不再提视图', async page => {
        const state = await page.eval(`(() => {
            applyI18n(document);
            const menu = document.querySelector('.menu-group .menu-item[data-section="pipeline-config"]');
            const section = document.getElementById('pipeline-config-section');
            return {
                menu: menu.textContent.trim(),
                title: section.querySelector('.section-header h2').textContent.trim(),
                subtitle: section.querySelector('.section-header .section-subtitle').textContent.trim(),
                routeTitle: t(OPSFLOW_CORE_ROUTES.find(r => r.section === 'pipeline-config').titleKey)
            };
        })()`);
        assert.strictEqual(state.menu, 'CI/CD 配置');
        assert.strictEqual(state.title, 'CI/CD 配置');
        assert.strictEqual(state.routeTitle, 'CI/CD 配置');
        assert.strictEqual(state.subtitle, '管理步骤、流水线模版和构建/部署模版');
    });

    test('CI/CD 配置只剩步骤、流水线模版、文件模版三个页签', async page => {
        const tabs = await page.eval(`Array.from(document.querySelectorAll('#pipeline-config-section .tab-buttons > .tab-btn')).map(b => b.dataset.tab)`);
        assert.deepStrictEqual(tabs, ['step-def', 'pipeline-mgmt', 'template']);
        assert.strictEqual(await page.eval(`!!document.querySelector('#pipeline-config-section #pipelineViewList')`), false);
    });

    test('社区版：用户管理是主菜单最后一项，后面直接是「系统设置」分组，没有视图管理', async page => {
        const state = await page.eval(`(() => ({
            order: ${TOP_LEVEL},
            next: document.querySelector('.menu-item[data-section="users"]').nextElementSibling.className
        }))()`);
        assert.strictEqual(state.order[state.order.length - 1], 'users', state.order.join(','));
        assert.ok(!state.order.includes('pipeline-views'), state.order.join(','));
        assert.strictEqual(state.next, 'menu-group');
    });

    test('扩展按 after("users") 插入的菜单（企业版操作审计）排在用户管理后面，主菜单里没有视图管理', async page => {
        const order = await page.eval(`(async () => {
            window.__uiManifest = { extensions: [{ id: 'audit', menuItems: [
                { section: 'audit', path: '/audit', labelKey: 'menu.audit', after: 'users', permission: 'audit:view', icon: '' }
            ] }] };
            await loadUiExtensions();
            return ${TOP_LEVEL};
        })()`);
        const users = order.indexOf('users');
        assert.deepStrictEqual(order.slice(users), ['users', 'audit'], order.join(','));
    });

    test('/pipeline-config 照常打开 CI/CD 配置，默认停在步骤管理', async page => {
        const state = await page.eval(`(() => {
            history.replaceState(null, '', '/pipeline-config');
            initSectionFromUrl();
            const section = document.querySelector('.content-section.active');
            return { active: section.id, path: location.pathname, tab: section.querySelector('.tab-btn.active').dataset.tab };
        })()`);
        assert.deepStrictEqual(state, { active: 'pipeline-config-section', path: '/pipeline-config', tab: 'step-def' });
    });

    test('提示文案指向新位置；CI/CD 流水线模版的提示不再重复写成 CI/CI/CD', async page => {
        const text = await page.eval(`({ none: t('pipeline.view.noneHint'), noTpl: t('pipeline.form.noTemplates') })`);
        assert.strictEqual(text.none, '请联系管理员在「工作视图 → 管理视图」中为你的角色分配视图');
        assert.strictEqual(text.noTpl, '暂无可用 CI 或 CI/CD 流水线模版，请先在「CI/CD 配置 → 流水线模版」中配置');
    });

    test('英文：菜单、页面标题和提示', async page => {
        const state = await page.eval(`(() => {
            setLocale('en');
            applyI18n(document);
            return {
                config: document.querySelector('.menu-item[data-section="pipeline-config"]').textContent.trim(),
                subtitle: document.querySelector('#pipeline-config-section .section-header .section-subtitle').textContent.trim(),
                none: t('pipeline.view.noneHint'),
                noTpl: t('pipeline.form.noTemplates')
            };
        })()`);
        assert.deepStrictEqual(state, {
            config: 'CI/CD Config',
            subtitle: 'Manage steps, pipeline templates and build/deploy templates',
            none: 'Ask an administrator to give your role a view in "Work View → Manage views"',
            noTpl: 'No CI or CI/CD pipeline templates available. Configure one in "CI/CD Config → Pipeline templates" first.'
        });
    });
});
