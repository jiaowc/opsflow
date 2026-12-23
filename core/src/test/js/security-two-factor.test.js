'use strict';
/**
 * 安全设置 → 两步验证：
 * - 策略只有「关闭」「全员强制」两个选项；
 * - 老环境存的「用户自愿开启」（optional）：两个都不选中，选项上方提示改选；没选就保存只提示、不发请求；
 * - 保存「全员强制」成功后，当前管理员适用两步验证且没绑定时马上打开可关闭的绑定弹窗，
 *   没绑定就关掉时提醒；已绑定、来源不适用的不弹；
 * - optional 时个人菜单、自助绑定、解除绑定照旧。
 * fixture：fixtures/security-two-factor.html（页签内容取自真实的 dashboard.html）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/**
 * 假后端：policy 是已保存的策略，enrolled / eligible 是当前管理员的状态；
 * cachedEnrolled 是页面打开时记下的绑定状态，默认和后端一致。
 */
async function setUp(page, opts) {
    const o = Object.assign({ policy: 'off', enrolled: false, eligible: true, confirm: true, saveStatus: 200, statusFails: false }, opts || {});
    if (o.cachedEnrolled === undefined) o.cachedEnrolled = o.enrolled;
    await page.eval(`(async () => {
        const server = window.__server = ${JSON.stringify(o)};
        window.__saves = [];
        window.__toasts = [];
        window.__confirms = [];
        window.notify = (message, type) => { window.__toasts.push({ message: String(message), type }); };
        window.confirmDialog = async message => { window.__confirms.push(String(message)); return server.confirm; };
        const json = (body, status) => Promise.resolve(new Response(JSON.stringify(body), { status: status || 200 }));
        const mine = () => ({ policy: server.policy, eligible: server.eligible, enrolled: server.enrolled, mustEnroll: false, recoveryCodesLeft: 10 });
        window.fetch = (url, init) => {
            const body = init && init.body ? JSON.parse(init.body) : null;
            switch (url) {
                case '/api/security/two-factor/summary':
                    return json({ policy: server.policy, enrolled: server.enrolled ? 3 : 2, eligible: 5 });
                case '/api/system/config/batch':
                    window.__saves.push(body);
                    if (server.saveStatus !== 200) return json({ message: '保存被拒绝' }, server.saveStatus);
                    server.policy = body.values.twoFactorPolicy;
                    return json({ success: true });
                case '/api/auth/user':
                    return json({ authenticated: true, username: 'admin', twoFactor: mine() });
                case '/api/auth/two-factor/status':
                    if (server.statusFails) return json({ success: false, message: 'x' }, 500);
                    return json(Object.assign({ success: true }, mine()));
                case '/api/auth/two-factor/enroll/start':
                    return json({ success: true, secret: 'TESTSECRET', otpauthUri: 'otpauth://totp/test', account: 'admin' });
                case '/api/auth/two-factor/enroll/confirm':
                    server.enrolled = true;
                    return json({ success: true, recoveryCodes: ['aaaa-bbbb'] });
                default:
                    return json({}, 404);
            }
        };
        currentUser = { username: 'admin', twoFactor: Object.assign(mine(), { enrolled: server.cachedEnrolled }) };
        updateTwoFactorMenuItem();
        await loadSecurityTwoFactorTab();
        return true;
    })()`);
}

const settle = `new Promise(resolve => setTimeout(resolve, 30))`;
const choose = (page, value) => page.eval(`(document.querySelector('[name="twoFactorPolicy"][value="${value}"]').click(), true)`);
const save = page => page.eval(`(async () => { await saveSecurityTwoFactor(); await ${settle}; return true; })()`);
const run = (page, code) => page.eval(`(async () => { await ${code}; await ${settle}; return true; })()`);

const read = page => page.eval(`(() => {
    const notice = document.getElementById('securityTwoFactorLegacyNotice');
    const modal = document.querySelector('#twoFactorModalHost .modal');
    return {
        checked: Array.from(document.querySelectorAll('[name="twoFactorPolicy"]:checked')).map(i => i.value),
        notice: notice && notice.offsetHeight > 0 ? notice.textContent.trim() : '',
        saves: window.__saves, toasts: window.__toasts, confirms: window.__confirms,
        modal: !!modal,
        closable: !!(modal && modal.querySelector('.modal-close')),
        menu: document.getElementById('twoFactorMenuItem').style.display !== 'none',
        saveDisabled: document.getElementById('securityTwoFactorSaveBtn').disabled,
        summary: document.getElementById('securityTwoFactorSummary').textContent
    };
})()`);
const warnings = state => state.toasts.filter(x => x.type === 'warning').map(x => x.message);

suite('安全设置：两步验证策略', '/__test__/core/security-two-factor.html', ({ test }) => {
    test('只有「关闭」「全员强制」两个选项，没有残留的 optional 文案', async page => {
        assert.deepStrictEqual(await page.eval(`Array.from(document.querySelectorAll('[name="twoFactorPolicy"]')).map(i => i.value)`), ['off', 'required']);
        assert.strictEqual(await page.eval(`t('security.policy.optional')`), 'security.policy.optional');
    });

    for (const policy of ['off', 'required']) {
        test(`当前是 ${policy}：选中它，不显示提示`, async page => {
            await setUp(page, { policy });
            const state = await read(page);
            assert.deepStrictEqual(state.checked, [policy]);
            assert.strictEqual(state.notice, '');
        });
    }

    test('当前是 optional：两个都不选中，选项上方有提示；切换语言后提示跟着换', async page => {
        await setUp(page, { policy: 'optional' });
        const state = await read(page);
        assert.deepStrictEqual(state.checked, []);
        assert.match(state.notice, /已取消的「用户自愿开启」/);
        assert.match(state.notice, /请改选「关闭」或「全员强制」后保存/);
        assert.strictEqual(await page.eval(`!!(document.getElementById('securityTwoFactorLegacyNotice')
            .compareDocumentPosition(document.querySelector('.policy-options')) & Node.DOCUMENT_POSITION_FOLLOWING)`), true);
        try {
            await page.eval(`(setLocale('en'), true)`);
            assert.match((await read(page)).notice, /no longer available/);
        } finally {
            await page.eval(`(setLocale('zh'), true)`);
        }
    });

    test('optional 时没选就保存：提示先选一个，不发请求', async page => {
        await setUp(page, { policy: 'optional' });
        await save(page);
        const state = await read(page);
        assert.deepStrictEqual(state.saves, []);
        assert.deepStrictEqual(state.confirms, []);
        assert.deepStrictEqual(warnings(state), ['请先选择「关闭」或「全员强制」']);
    });

    test('optional 改选「关闭」保存后提示消失', async page => {
        await setUp(page, { policy: 'optional' });
        await choose(page, 'off');
        await save(page);
        const state = await read(page);
        assert.deepStrictEqual(state.saves, [{ configType: 'security', values: { twoFactorPolicy: 'off' } }]);
        assert.deepStrictEqual(state.checked, ['off']);
        assert.strictEqual(state.notice, '');
        assert.strictEqual(state.modal, false);
    });

    test('optional 时个人菜单照常显示，已绑定的可以解除绑定', async page => {
        await setUp(page, { policy: 'optional', enrolled: true });
        assert.strictEqual((await read(page)).menu, true);
        await run(page, 'openTwoFactorModal(false)');
        assert.strictEqual(await page.eval(`!!document.querySelector('#twoFactorModalHost .btn-danger')`), true);
    });

    test('保存「全员强制」、自己没绑定：确认框多一句，保存后打开可关闭的绑定弹窗', async page => {
        await setUp(page, { policy: 'optional' });
        await choose(page, 'required');
        await save(page);
        const state = await read(page);
        assert.strictEqual(state.confirms.length, 1);
        assert.match(state.confirms[0], /3 位用户/);
        assert.match(state.confirms[0], /保存后会马上请你绑定，绑定成功前不要退出登录/);
        assert.strictEqual(state.saves.length, 1);
        assert.strictEqual(state.modal, true);
        assert.strictEqual(state.closable, true);
        assert.strictEqual(state.notice, '');
        assert.strictEqual(state.saveDisabled, false);
    });

    for (const c of [{ name: '已绑定', opts: { enrolled: true } }, { name: '来源不适用', opts: { eligible: false } }]) {
        test(`保存「全员强制」、自己${c.name}：确认框不加那句，也不弹绑定`, async page => {
            await setUp(page, c.opts);
            await choose(page, 'required');
            await save(page);
            const state = await read(page);
            assert.strictEqual(state.saves.length, 1);
            assert.doesNotMatch(state.confirms[0], /马上请你绑定/);
            assert.strictEqual(state.modal, false);
        });
    }

    test('页面打开后绑定被重置过：按后端最新状态判断，仍然弹绑定', async page => {
        await setUp(page, { enrolled: false, cachedEnrolled: true });
        await choose(page, 'required');
        await save(page);
        const state = await read(page);
        assert.match(state.confirms[0], /马上请你绑定/);
        assert.strictEqual(state.modal, true);
    });

    test('确认框点取消、保存失败：都不弹绑定', async page => {
        await setUp(page, { confirm: false });
        await choose(page, 'required');
        await save(page);
        let state = await read(page);
        assert.deepStrictEqual(state.saves, []);
        assert.strictEqual(state.modal, false);
        assert.strictEqual(state.saveDisabled, false);

        await setUp(page, { saveStatus: 500 });
        await choose(page, 'required');
        await save(page);
        state = await read(page);
        assert.strictEqual(state.saves.length, 1);
        assert.strictEqual(state.modal, false);
    });

    test('连点保存：只确认一次、只提交一次', async page => {
        await setUp(page);
        await choose(page, 'required');
        await run(page, 'Promise.all([saveSecurityTwoFactor(), saveSecurityTwoFactor()])');
        const state = await read(page);
        assert.strictEqual(state.confirms.length, 1);
        assert.strictEqual(state.saves.length, 1);
    });

    test('没绑定就关掉弹窗：提醒一次，页面能改回「关闭」', async page => {
        await setUp(page);
        await choose(page, 'required');
        await save(page);
        await run(page, 'tfRequestClose()');
        let state = await read(page);
        assert.strictEqual(state.modal, false);
        assert.deepStrictEqual(warnings(state), ['你还没绑定两步验证，下次登录必须先绑定。绑不上的话，可以趁现在还登录着改回「关闭」。']);

        await choose(page, 'off');
        await save(page);
        state = await read(page);
        assert.deepStrictEqual(state.saves.map(s => s.values.twoFactorPolicy), ['required', 'off']);
        assert.deepStrictEqual(state.checked, ['off']);
        assert.strictEqual(state.modal, false);
    });

    test('绑定状态加载失败时关掉弹窗，同样提醒', async page => {
        await setUp(page, { statusFails: true });
        await choose(page, 'required');
        await save(page);
        await run(page, 'tfRequestClose()');
        assert.strictEqual(warnings(await read(page)).length, 1);
    });

    for (const c of [
        { name: '点「完成」', code: `(tfOnCodesSaved(true), tfFinish())` },
        { name: '在恢复码那一步直接关掉', code: `tfRequestClose()` }
    ]) {
        test(`绑定成功后${c.name}：不提醒没绑定，已绑定人数刷新`, async page => {
            await setUp(page);
            await choose(page, 'required');
            await save(page);
            await run(page, 'tfStartEnroll()');
            await page.eval(`(tfGoVerify(), document.getElementById('tfCode').value = '123456', true)`);
            await run(page, 'tfConfirmEnroll()');
            await run(page, c.code);
            const state = await read(page);
            assert.strictEqual(state.modal, false);
            assert.deepStrictEqual(warnings(state), []);
            assert.match(state.summary, /已绑定 3 人/);
        });
    }

    test('从个人菜单打开再关掉：不提醒', async page => {
        await setUp(page, { policy: 'optional' });
        await run(page, 'openTwoFactorModal(false)');
        await run(page, 'tfRequestClose()');
        assert.deepStrictEqual(warnings(await read(page)), []);
    });
});
