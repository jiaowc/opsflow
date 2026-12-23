'use strict';
/**
 * 质量步骤：步骤定义页新增「测试」test、「代码扫描」code_scan 两种类型（接口约定见 quality-steps-api.md §1）。
 * - 测试：阶段 CI / CD 都能选，新建预选 CI；测试代码来源三选一，选「单独的测试仓库」才显示仓库地址和分支，且仓库地址必填；
 *   「填入示例」按当前阶段显示不同的一组，点了覆盖测试命令和报告路径；测试命令必填；测试不通过时 fail / warn。
 * - 代码扫描：SonarQube 组件下拉（GET /api/component/options?type=sonarqube，只列启用的 sonarqube 组件）；
 *   「等待质量门禁」开关默认开，保存成 "true" / "false"；只能放 CI 阶段，选 CD 时提示且不能保存；新建时超时预填 900 秒。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js、ui.js、step-def.js、template.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const COMPONENTS = [
    { id: 7, name: '公司 Sonar', type: 'sonarqube', url: 'http://sonar.local', status: 1 },
    { id: 8, name: '旧 Sonar', type: 'sonarqube', url: 'http://old.sonar', status: 0 },
    { id: 9, name: 'GitLab', type: 'gitlab', url: 'http://gitlab.local', status: 1 }
];

async function stub(page, stepDef) {
    await page.eval(`(() => {
        window.__notes = [];
        window.__saved = null;
        window.__componentUrls = [];
        window.notify = msg => { window.__notes.push(String(msg)); };
        window.loadStepDefs = () => Promise.resolve();
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const u = String(url);
            const json = body => Promise.resolve(new Response(JSON.stringify(body), { status: 200 }));
            if (method === 'GET' && /\\/api\\/pipeline-step-def\\/\\d+$/.test(u)) return json(${JSON.stringify(stepDef || {})});
            if (method === 'GET' && u.indexOf('/api/component/options') === 0) {
                window.__componentUrls.push(u);
                return json(${JSON.stringify(COMPONENTS)});
            }
            if (method === 'POST' || method === 'PUT') { window.__saved = JSON.parse(opts.body); return json({}); }
            if (method === 'GET') return json([]);
            return json({});
        };
        return true;
    })()`);
}

/** 打开新建弹窗并选好类型 */
function openCreate(stepType) {
    return `(async () => {
        showCreateStepDefModal();
        const form = document.querySelector('#createStepDefForm');
        const select = form.querySelector('[name="stepType"]');
        select.value = '${stepType}';
        await onStepDefTypeChange(select);
        return true;
    })()`;
}

const F = '#createStepDefForm';

/** 字段外层是否显示（带 data-field-key 的外层元素没有 hidden） */
function shown(key, form) {
    return `(() => {
        const el = document.querySelector('${form || F} [data-field-key="${key}"]');
        if (!el) return null;
        return !el.hidden && getComputedStyle(el).display !== 'none';
    })()`;
}

function presetNames(form) {
    return `Array.from(document.querySelectorAll('${form || F} [data-step-presets] button')).map(b => b.textContent.trim())`;
}

function setPhase(value, form) {
    return `(() => {
        const s = document.querySelector('${form || F} [name="phase"]');
        s.value = '${value}';
        s.dispatchEvent(new Event('change', { bubbles: true }));
        return true;
    })()`;
}

function setValue(name, value, form) {
    return `(() => {
        const el = document.querySelector('${form || F} [name="${name}"]');
        el.value = ${JSON.stringify(value)};
        el.dispatchEvent(new Event('change', { bubbles: true }));
        el.dispatchEvent(new Event('input', { bubbles: true }));
        return true;
    })()`;
}

function collect(form) {
    return `(() => {
        const data = collectStepDefFormData(document.querySelector('${form || F}'));
        return { data, notes: window.__notes.slice() };
    })()`;
}

suite('质量步骤：步骤定义表单', '/__test__/core/delete-reject.html', ({ test }) => {
    test('类型下拉有「测试」「代码扫描」；选「测试」预选 CI 阶段', async page => {
        await stub(page);
        await page.eval(openCreate('test'));
        const r = await page.eval(`(() => {
            const opts = Array.from(document.querySelectorAll('${F} [name="stepType"] option')).map(o => [o.value, o.textContent.trim()]);
            return { opts, phase: document.querySelector('${F} [name="phase"]').value };
        })()`);
        assert.ok(r.opts.some(o => o[0] === 'test' && o[1] === '测试'), JSON.stringify(r.opts));
        assert.ok(r.opts.some(o => o[0] === 'code_scan' && o[1] === '代码扫描'), JSON.stringify(r.opts));
        assert.strictEqual(r.phase, 'ci');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('测试代码来源默认「流水线工作目录」，只有选「单独的测试仓库」才显示仓库地址和分支', async page => {
        await stub(page);
        await page.eval(openCreate('test'));
        const opts = await page.eval(`Array.from(document.querySelectorAll('${F} [name="content_codeSource"] option')).map(o => [o.value, o.textContent.trim()])`);
        assert.deepStrictEqual(opts, [['workspace', '流水线工作目录'], ['git', '单独的测试仓库'], ['none', '不需要代码']]);
        assert.strictEqual(await page.eval(shown('testRepo')), false);
        assert.strictEqual(await page.eval(shown('testBranch')), false);
        await page.eval(setValue('content_codeSource', 'git'));
        assert.strictEqual(await page.eval(shown('testRepo')), true);
        assert.strictEqual(await page.eval(shown('testBranch')), true);
        await page.eval(setValue('content_codeSource', 'none'));
        assert.strictEqual(await page.eval(shown('testRepo')), false);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('保存：测试命令必填；选测试仓库时仓库地址必填；不选测试仓库时不带仓库字段', async page => {
        await stub(page);
        await page.eval(openCreate('test'));
        await page.eval(setValue('name', '单元测试'));
        let r = await page.eval(collect());
        assert.strictEqual(r.data, null);
        assert.ok(r.notes.some(n => n.includes('测试命令')), JSON.stringify(r.notes));

        await page.eval(setValue('content_testCommand', 'mvn -B test'));
        await page.eval(setValue('content_codeSource', 'git'));
        r = await page.eval(collect());
        assert.strictEqual(r.data, null);
        assert.ok(r.notes.some(n => n.includes('测试仓库地址')), JSON.stringify(r.notes));

        await page.eval(setValue('content_testRepo', 'https://git.local/qa/api-tests.git'));
        r = await page.eval(collect());
        assert.ok(r.data, JSON.stringify(r.notes));
        assert.strictEqual(r.data.stepType, 'test');
        assert.strictEqual(r.data.phase, 'ci');
        assert.strictEqual(r.data.contentConfig.codeSource, 'git');
        assert.strictEqual(r.data.contentConfig.testRepo, 'https://git.local/qa/api-tests.git');
        assert.strictEqual(r.data.contentConfig.testBranch, 'main');
        assert.strictEqual(r.data.contentConfig.failMode, 'fail');

        // 填过仓库后改回工作目录：隐藏的仓库字段不保存
        await page.eval(setValue('content_codeSource', 'workspace'));
        r = await page.eval(collect());
        assert.ok(r.data, JSON.stringify(r.notes));
        assert.strictEqual(r.data.contentConfig.codeSource, 'workspace');
        assert.strictEqual('testRepo' in r.data.contentConfig, false, JSON.stringify(r.data.contentConfig));
        assert.strictEqual('testBranch' in r.data.contentConfig, false, JSON.stringify(r.data.contentConfig));
        assert.deepStrictEqual(page.errors(), []);
    });

    test('「测试不通过时」两个选项：流水线失败 / 只提示不中断', async page => {
        await stub(page);
        await page.eval(openCreate('test'));
        const opts = await page.eval(`Array.from(document.querySelectorAll('${F} [name="content_failMode"] option')).map(o => [o.value, o.textContent.trim()])`);
        assert.deepStrictEqual(opts, [['fail', '流水线失败'], ['warn', '只提示不中断']]);
    });

    test('「填入示例」按阶段切换：CI 是单元测试，CD 是部署后测试；点了覆盖命令和报告路径', async page => {
        await stub(page);
        await page.eval(openCreate('test'));
        assert.deepStrictEqual(await page.eval(presetNames()), ['Maven', 'Gradle', 'npm', 'Go']);
        await page.eval(setValue('content_testCommand', '旧命令'));
        await page.eval(`(document.querySelector('${F} [data-step-presets] button[data-preset="maven"]').click(), true)`);
        let v = await page.eval(`({ cmd: document.querySelector('${F} [name="content_testCommand"]').value, rp: document.querySelector('${F} [name="content_reportPaths"]').value })`);
        assert.deepStrictEqual(v, { cmd: 'mvn -B test', rp: '**/target/surefire-reports/TEST-*.xml' });

        await page.eval(setPhase('cd'));
        assert.deepStrictEqual(await page.eval(presetNames()), ['pytest', 'newman', 'JMeter']);
        await page.eval(`(document.querySelector('${F} [data-step-presets] button[data-preset="jmeter"]').click(), true)`);
        v = await page.eval(`({
            cmd: document.querySelector('${F} [name="content_testCommand"]').value,
            rp: document.querySelector('${F} [name="content_reportPaths"]').value,
            note: (document.querySelector('${F} [data-step-preset-note]') || {}).textContent || ''
        })`);
        assert.strictEqual(v.cmd, 'jmeter -n -t smoke.jmx -Jenv=${namespace} -l reports/result.jtl');
        assert.strictEqual(v.rp, '');
        assert.match(v.note, /jtl/);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('代码扫描：组件下拉只列启用的 SonarQube 组件；等待质量门禁默认开，保存成 "true" / "false"', async page => {
        await stub(page);
        await page.eval(openCreate('code_scan'));
        const r = await page.eval(`(() => ({
            urls: window.__componentUrls.slice(),
            opts: Array.from(document.querySelectorAll('${F} [name="content_componentId"] option')).map(o => [o.value, o.textContent.trim()]),
            wait: document.querySelector('${F} [name="content_waitQualityGate"]').checked,
            phase: document.querySelector('${F} [name="phase"]').value,
            timeout: document.querySelector('${F} [name="timeoutSeconds"]').value
        }))()`);
        assert.ok(r.urls.some(u => u === '/api/component/options?type=sonarqube'), JSON.stringify(r.urls));
        assert.deepStrictEqual(r.opts.filter(o => o[0]).map(o => o[0]), ['7'], JSON.stringify(r.opts));
        assert.strictEqual(r.wait, true);
        assert.strictEqual(r.phase, 'ci');
        assert.strictEqual(r.timeout, '900');

        await page.eval(setValue('name', '代码扫描'));
        let c = await page.eval(collect());
        assert.strictEqual(c.data, null);
        assert.ok(c.notes.some(n => n.includes('SonarQube')), JSON.stringify(c.notes));

        await page.eval(setValue('content_componentId', '7'));
        await page.eval(`(document.querySelector('${F} [data-step-presets] button[data-preset="maven"]').click(), true)`);
        c = await page.eval(collect());
        assert.ok(c.data, JSON.stringify(c.notes));
        assert.deepStrictEqual(c.data.contentConfig, {
            componentId: '7',
            scanCommand: 'mvn -B -DskipTests verify org.sonarsource.scanner.maven:sonar-maven-plugin:3.11.0.3922:sonar -Dsonar.host.url=${sonarHostUrl} -Dsonar.projectKey=${serviceName}',
            waitQualityGate: 'true'
        });
        await page.eval(`(() => { const cb = document.querySelector('${F} [name="content_waitQualityGate"]'); cb.checked = false; return true; })()`);
        c = await page.eval(collect());
        assert.strictEqual(c.data.contentConfig.waitQualityGate, 'false');
        assert.strictEqual(c.data.timeoutSeconds, 900);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('代码扫描的 Maven 示例用完整插件坐标（带版本），不用 sonar:sonar 短前缀：项目没配插件组也能跑', async page => {
        await stub(page);
        await page.eval(openCreate('code_scan'));
        await page.eval(`(document.querySelector('${F} [data-step-presets] button[data-preset="maven"]').click(), true)`);
        const cmd = await page.eval(`document.querySelector('${F} [name="content_scanCommand"]').value`);
        assert.match(cmd, /(^|\s)org\.sonarsource\.scanner\.maven:sonar-maven-plugin:\d+(\.\d+)+:sonar(\s|$)/, cmd);
        assert.doesNotMatch(cmd, /(^|\s)sonar:sonar(\s|$)/, cmd);
    });

    test('代码扫描选 Maven 示例：提示构建节点要 JDK 11 及以上和切换 JAVA_HOME 的写法；换 Gradle 示例提示消失', async page => {
        await stub(page);
        await page.eval(openCreate('code_scan'));
        const note = `(() => { const el = document.querySelector('${F} [data-step-preset-note]'); return el && !el.hidden ? el.textContent.trim() : ''; })()`;
        assert.strictEqual(await page.eval(note), '');
        await page.eval(`(document.querySelector('${F} [data-step-presets] button[data-preset="maven"]').click(), true)`);
        const text = await page.eval(note);
        assert.match(text, /JDK 11 及以上/, text);
        assert.ok(text.includes('JAVA_HOME=/opt/jdk-17 PATH=/opt/jdk-17/bin:$PATH mvn'), text);
        assert.match(text, /UnsupportedClassVersionError/, text);
        await page.eval(`(document.querySelector('${F} [data-step-presets] button[data-preset="gradle"]').click(), true)`);
        assert.strictEqual(await page.eval(note), '');
    });

    test('英文界面：代码扫描 Maven 示例的 JDK 提示是英文', async page => {
        await stub(page);
        await page.eval(`(setLocale('en'), true)`);
        await page.eval(openCreate('code_scan'));
        await page.eval(`(document.querySelector('${F} [data-step-presets] button[data-preset="maven"]').click(), true)`);
        const text = await page.eval(`document.querySelector('${F} [data-step-preset-note]').textContent.trim()`);
        assert.match(text, /JDK 11 or later/, text);
        assert.ok(text.includes('JAVA_HOME=/opt/jdk-17 PATH=/opt/jdk-17/bin:$PATH mvn'), text);
        assert.doesNotMatch(text, /[\u4e00-\u9fff]/, text);
    });

    test('代码扫描选 CD 阶段：提示只能放 CI，且不能保存；改回 CI 提示消失', async page => {
        await stub(page);
        await page.eval(openCreate('code_scan'));
        const warn = `(() => { const el = document.querySelector('${F} [data-phase-warning]'); return el && !el.hidden ? el.textContent.trim() : ''; })()`;
        assert.strictEqual(await page.eval(warn), '');
        await page.eval(setPhase('cd'));
        assert.strictEqual(await page.eval(warn), '代码扫描只能放在 CI 阶段');
        await page.eval(setValue('name', '代码扫描'));
        await page.eval(setValue('content_componentId', '7'));
        await page.eval(setValue('content_scanCommand', 'sonar-scanner'));
        const c = await page.eval(collect());
        assert.strictEqual(c.data, null);
        assert.ok(c.notes.includes('代码扫描只能放在 CI 阶段'), JSON.stringify(c.notes));
        await page.eval(setPhase('ci'));
        assert.strictEqual(await page.eval(warn), '');
        // 测试步骤选 CD 不提示
        await page.eval(`(async () => { const s = document.querySelector('${F} [name="stepType"]'); s.value = 'test'; await onStepDefTypeChange(s); return true; })()`);
        await page.eval(setPhase('cd'));
        assert.strictEqual(await page.eval(warn), '');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('从代码扫描换成其他类型：自动填的 900 秒超时清掉；用户自己改过的超时保留', async page => {
        await stub(page);
        await page.eval(openCreate('code_scan'));
        await page.eval(`(async () => { const s = document.querySelector('${F} [name="stepType"]'); s.value = 'test'; await onStepDefTypeChange(s); return true; })()`);
        assert.strictEqual(await page.eval(`document.querySelector('${F} [name="timeoutSeconds"]').value`), '');
        await page.eval(`(async () => { const s = document.querySelector('${F} [name="stepType"]'); s.value = 'code_scan'; await onStepDefTypeChange(s); return true; })()`);
        await page.eval(setValue('timeoutSeconds', '1200'));
        await page.eval(`(async () => { const s = document.querySelector('${F} [name="stepType"]'); s.value = 'test'; await onStepDefTypeChange(s); return true; })()`);
        assert.strictEqual(await page.eval(`document.querySelector('${F} [name="timeoutSeconds"]').value`), '1200');
    });

    test('编辑 CD 阶段、来源为测试仓库的测试步骤：回显各项，示例是部署后测试那一组', async page => {
        await stub(page, {
            id: 31, name: '冒烟测试', stepType: 'test', phase: 'cd', timeoutSeconds: 600, status: 1,
            contentConfig: { codeSource: 'git', testRepo: 'https://git.local/qa/smoke.git', testBranch: '${imageTag}',
                testCommand: 'pytest', reportPaths: 'reports/junit.xml', failMode: 'warn' }
        });
        await page.eval('(async () => { await editStepDef(31); return true; })()');
        const E = '#editStepDefForm';
        const r = await page.eval(`(() => {
            const v = n => document.querySelector('${E} [name="' + n + '"]').value;
            return { src: v('content_codeSource'), repo: v('content_testRepo'), branch: v('content_testBranch'), mode: v('content_failMode'), cmd: v('content_testCommand') };
        })()`);
        assert.deepStrictEqual(r, { src: 'git', repo: 'https://git.local/qa/smoke.git', branch: '${imageTag}', mode: 'warn', cmd: 'pytest' });
        assert.strictEqual(await page.eval(shown('testRepo', E)), true);
        assert.deepStrictEqual(await page.eval(presetNames(E)), ['pytest', 'newman', 'JMeter']);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('编辑代码扫描：已停用的组件保留原值并标注；waitQualityGate 为 "false" 时开关是关的', async page => {
        await stub(page, {
            id: 32, name: '扫描', stepType: 'code_scan', phase: 'ci', timeoutSeconds: 900, status: 1,
            contentConfig: { componentId: '8', scanCommand: 'sonar-scanner', waitQualityGate: 'false' }
        });
        await page.eval('(async () => { await editStepDef(32); return true; })()');
        const E = '#editStepDefForm';
        const r = await page.eval(`(() => {
            const s = document.querySelector('${E} [name="content_componentId"]');
            return { value: s.value, text: s.options[s.selectedIndex].textContent, wait: document.querySelector('${E} [name="content_waitQualityGate"]').checked };
        })()`);
        assert.strictEqual(r.value, '8');
        assert.match(r.text, /旧 Sonar/);
        assert.strictEqual(r.wait, false);
    });

    test('英文界面：类型和选项有英文文案', async page => {
        await stub(page);
        await page.eval(`(setLocale('en'), true)`);
        await page.eval(openCreate('test'));
        const r = await page.eval(`(() => ({
            types: Array.from(document.querySelectorAll('${F} [name="stepType"] option')).map(o => o.textContent.trim()),
            src: Array.from(document.querySelectorAll('${F} [name="content_codeSource"] option')).map(o => o.textContent.trim()),
            mode: Array.from(document.querySelectorAll('${F} [name="content_failMode"] option')).map(o => o.textContent.trim())
        }))()`);
        assert.ok(r.types.includes('Test') && r.types.includes('Code scan'), JSON.stringify(r.types));
        assert.ok(r.src.every(s => /^[\x20-\x7e…]+$/.test(s)), JSON.stringify(r.src));
        assert.ok(r.mode.every(s => /^[\x20-\x7e…]+$/.test(s)), JSON.stringify(r.mode));
    });
});
