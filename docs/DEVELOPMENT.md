# 开发指南

面向贡献者：搭本地环境、构建、测试、提交。代码结构和关键机制见 [ARCHITECTURE.md](ARCHITECTURE.md)；Issue、PR 的流程和要求见 [CONTRIBUTING.md](../CONTRIBUTING.md)。

## 1. 本地环境

| 依赖 | 要求 |
|---|---|
| JDK | **17**。父 POM 的 maven-enforcer-plugin 限定 `[17,22)`，项目按 JDK 17 构建和发布，JDK 22 及以上没有验证过 |
| Maven | 3.6+ |
| MySQL | 8.4 或 8.0（推荐 8.4），字符集 `utf8mb4` |
| Node.js | 只用来跑 `scripts/dev` 下的前端检查和前端测试，不参与构建。前端测试要 **Node 20 及以上**（CI 用 24 LTS）；`check-*.js` 对版本没有要求 |
| Chrome / Chromium | 可选：跑前端测试时需要（headless 运行，不用打开窗口） |
| Docker | 可选：跑 Compose、镜像和 `scripts/local` 下的辅助环境时需要 |

`mvn -v` 显示的不是 JDK 17 时（如系统默认是 JDK 8，或装的是更新的 JDK），先指定 `JAVA_HOME`：

```bash
# macOS：brew install openjdk@17 后用下面的路径；也可以用 /usr/libexec/java_home -v 17 查
# Linux：填 JDK 17 的安装目录，如 /usr/lib/jvm/java-17-openjdk
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
mvn -v    # 确认 Java version: 17.x
```

### 数据库

建一个空库，表结构和默认数据由应用启动时自动建立（Flyway）：

```bash
mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS opsflow DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
```

想要一套现成的集群、环境、节点、服务示例联调时（可选）：

```bash
mysql -u root -p opsflow < scripts/database/sample/sample-data.sql
```

示例数据里的节点密码和凭据配置是空的，编辑这些记录时要先补上才能保存。详见 [scripts/database/README.md](../scripts/database/README.md)。

### 配置

配置只有一个文件 `config/application.yml`，库密码等用环境变量传入，不写进仓库：

```bash
export DB_PASSWORD='你的库密码'
# 要连别的库再设：export DB_URL='jdbc:mysql://host:3306/opsflow?...' DB_USERNAME=opsflow
# 要看 DEBUG 日志：export LOGGING_LEVEL_COM_OPSFLOW=DEBUG
```

默认连 `127.0.0.1:3306/opsflow`，账号 `root`。配置规则见 [config/README.md](../config/README.md)。

### 本地辅助环境（`scripts/local`）

跑通完整流水线需要构建节点、镜像仓库和 K8s 集群。`scripts/local` 下有用 Docker 模拟这些依赖的脚本，只用于本机调试：

| 目录 | 内容 |
|---|---|
| [build-nodes](../scripts/local/build-nodes/README.md) | 两个容器模拟构建节点，经 SSH 接入，带 JDK、Maven、Node、Git、Docker CLI |
| [harbor-nexus](../scripts/local/harbor-nexus/README.md) | 本机 Harbor 和 Nexus，用于镜像推送和组件连通性测试 |
| [k8s](../scripts/local/k8s/README.md) | 可一键销毁的 kind 集群和一个带 kubectl 的部署节点，不写入本机 `~/.kube` |

每个目录都有 `start.sh` / `stop.sh` 和把它接入 OpsFlow 的 `configure-opsflow.sh`，用法见各自的 README。这些环境里的账号密码是公开的调试口令，不要用在其他地方。

## 2. 构建和运行

```bash
mvn clean package -DskipTests                # 产物：app/target/opsflow.jar
java -jar app/target/opsflow.jar     # 在项目根目录执行，从 ./config 读配置
```

- **必须在项目根目录启动**：配置在 `config/`，不在 jar 里。IDE 里运行启动类时，工作目录也要设成项目根目录（IntelliJ IDEA 默认就是）。
- 浏览器打开 <http://localhost:8080>，初始账号 `admin` / `admin`，首次登录会被要求修改密码。
- 也可以 `docker compose up -d --build`：从源码构建镜像，连同 MySQL 一起启动（根目录的 `docker-compose.yml` 只给开发用）。
- 对外的部署方式（jar 包、docker 单服务、docker-compose 一体）和部署包见 [部署文档](deployment/DEPLOYMENT.md)；部署包由 `scripts/release/package-deploy.sh` 生成，改了 `deploy/` 下的脚本可以用它打包后在临时目录实测。
- 离线安装包（镜像打在包里）由 `scripts/release/package-offline.sh <版本> <amd64|arm64> [--mode compose|docker] [--image <镜像>]` 生成，模板在 `deploy/offline/`（`__VERSION__` 等占位符，`@license-start` / `@license-else` / `@license-end` 标记行和行内 `{{L:…||…}}` 区分带不带 License 的发行版，社区版不带）。企业版用同一份脚本和模板，只通过参数改项目名、包名、镜像本地标签、文档和自检关键字，所以改模板时两边都会受影响。打包机的 Docker 要用经典镜像存储（containerd 镜像存储下拉取其他架构的镜像后 `docker save` 找不到）。`scripts/dev/check-package-offline.sh` 用空镜像检查社区版和带 License 两种包，CI 的 lint 会跑。

### 前端没有构建步骤

页面、脚本、样式都在 `core/src/main/resources/static`，由 Spring Boot 直接提供。不需要 npm install，也不需要打包。从 IDE 运行时改完刷新浏览器即可；用 jar 运行时要重新打包。

### 弹窗选档

**可选能力，内置弹窗默认不用**：平台内置的弹窗大多是默认的 800 宽、单列表单（运行实例 1180、企业版带上线模块的弹窗 1100 由各自的 CSS 规则加宽）。例外：新建/编辑服务、环境、项目用 `md` 640，新建/编辑步骤用 `ml` 720，仍是单列。扩展、私有页面需要时可以按下面的写法选档、排两列。

通用弹窗 `showModal(title, content, onConfirm, options)` 用 `options.size` 选宽度，不传就是 800：

| size | 宽度 | 适合 |
| --- | --- | --- |
| `sm` | 520 | 字段少（3～5 个）的简单表单 |
| `md` | 640 | 字段多、能排成两列的表单；字段都短的单列表单 |
| `ml` | 720 | 单列表单里有代码、模版内容框（如步骤） |
| `lg`（默认） | 800 | 列表、代码编辑框、嵌套卡片 |
| `xl` | 1100 | 每行有多个下拉框的明细行 |
| `full` | 1180 | 宽表格 |

- 窄窗口下不超过视口：`sm`～`lg` 最多 90vw，`xl`、`full` 最多 95vw。
- 第 4 个参数也可以直接传 `'small'` / `'medium'` / `'large'`，或 `size` 写这几个别名。未知值按默认 800 处理。内置弹窗不传它。
- 表单排版的公共类（可选）：
  - `.form-grid`：两列栅格，字段按模板顺序从左到右、从上到下排。要并排的字段在模板里相邻，**不要用 CSS `order`**，保证 Tab 顺序和视觉一致。
  - `.span-all`：在 `.form-grid` 里占整行（长文本、多行输入框、勾选列表）。
  - `.form-grid.cols-narrow-first`：左列 200px（如「环境｜服务」）；`.form-grid.cols-narrow-last`：右列 160px（如「主机｜端口」）。
  - `.form-grid` 可以直接加在 `<form>` 上，也可以只包住其中相邻的两项。
  - 单列表单里的短字段用 `.field-xs`（160，端口、超时）、`.field-sm`（240，状态、类型）、`.field-md`（360，名称、负责人、项目、环境），只限最大宽度。放进 `.form-grid` 的字段不用加。
  - `.modal-form-scroll`：弹窗里内容很长的表单自己滚动，高度留出标题和按钮栏，弹窗本身不滚动、「确认」始终可见（内置的流水线任务、流水线模版表单在用）。不要在模板里写行内 `max-height`。
- 旧的 `.form-row`（自动列数）没有页面使用，为兼容先保留，新代码用 `.form-grid`。

### 列表行操作、按钮与徽标

**列表操作列**：主操作直接放在行里，删除等危险操作收进行尾的 ⋯「更多」菜单，统一用 `utils.js` 的 `renderRowActions`，不要自己拼删除按钮：

```js
renderRowActions(
    `<button class="btn-edit" onclick="editFoo(${item.id})">${t('common.modify')}</button>`,  // 行内按钮，调用方负责转义
    [{ label: t('common.delete'), fn: 'deleteFoo', args: [item.id], tone: 'danger' }],          // 「更多」菜单项
    { className: 'table-actions' }                                                             // 可选，外层类名，默认 table-actions
)
```

- 菜单项字段：`label`、`fn`（window 上的函数名）、`args`（只放数字、字符串等能 JSON 序列化的值）、`tone: 'danger'`（红字）、`disabled` + `reason`（置灰并在菜单里写原因，如「不能删除自己」）、`hint`（鼠标悬停说明）、`separated`（前面加分隔线）。删除项点了仍调原来的删除函数，确认弹窗不变。
- 菜单项以 JSON 存在 ⋯ 按钮的 `data-row-menu` 上，点击时由 `openRowActionMenu` 打开（内部用 `toggleRowActionMenu`）；不用登记全局表。局部刷新一行时用 `setRowActionMenuItems(⋯按钮, 菜单项)` 更新菜单。
- 没有菜单项时不出 ⋯；需要各行对齐时传 `{ placeholder: true }` 输出同宽占位。
- `toggleRowActionMenu` / `rowMoreButtonHtml` 仍可直接用（`rowMoreButtonHtml` 新增可选的第 4 个参数，给 ⋯ 按钮加属性）。

**按钮层级**：

| 类 | 用途 |
| --- | --- |
| `.btn-primary` | 主要操作（运行、发布、审批通过、保存）。紫色只表示「主要操作」 |
| `.btn-secondary` | 次要操作（回滚、测试、刷新） |
| `.btn-edit` | 修改、编辑 |
| `.btn-danger` | 危险操作；列表里放进「更多」菜单，不再放在行内；弹窗底部是实心红 |
| `.btn-success` | 只用于表示「成功 / 已通过」的状态按钮（如集群「测试通过」），不要再用作运行、发布 |

禁用态（`disabled`）所有按钮统一灰底（`--bg-muted`）灰字（`--text-4`）灰边（`--border`），不用自己写透明度。

**状态徽标**：统一用 `<span class="badge tone-success">成功</span>`，tone 取 `success` / `danger` / `warning` / `info` / `neutral`（淡底深色字、不加粗）。旧类 `.status-tag.is-on/is-off`、`.status-success/failed/pending/building`、企业版 `.task-progress-badge.tone-*` 保留可用，颜色与同 tone 的 `.badge` 一致。

**设计变量**（`style.css` `:root`）：字号 `--fs-xs/sm/base/lg/xl/2xl`（12/13/14/16/20/28；页面标题 20/600、卡片标题 16/600、正文 14、辅助 13/12、工作台大数字 28）；状态色 `--success*`、`--danger*`（含 `--danger-text`）、`--warning`/`--warning-text`/`--warning-soft`、`--info*`、`--neutral-text`/`--neutral-soft`；构建号、任务编号、耗时等数字用 `font-family: var(--font-mono); font-variant-numeric: tabular-nums;`，不加粗。

### 前端扩展点：组件类型（`registerComponentType`）

扩展脚本（经 `UiExtension.scripts()` 加载）可以给「系统设置 → 组件」登记新的组件类型。写法和 `registerUserSource` 一样：

```js
registerComponentType({
    value: 'nacos',                                   // 存进 component.type 的值
    get label() { return t('xxx.component.nacos'); }, // 下拉和列表显示的名称（已翻译）
    get urlHint() { return t('xxx.component.nacosUrlHint'); },            // 可选：访问地址下方的提示
    get urlPlaceholder() { return t('xxx.component.nacosUrlPlaceholder'); }, // 可选：访问地址的占位示例
    authFields: {                                     // 可选：按认证类型声明手动填写认证时多出的输入框
        token: [{ name: 'username', required: true,   // 值存进 authConfig.username
            get label() { return t('xxx.component.operator'); },
            get placeholder() { return t('xxx.component.operatorPlaceholder'); }, // 可选
            get hint() { return t('xxx.component.operatorHint'); } }]           // 可选：输入框下方的说明
    },
    rowActions: [{                                    // 可选：组件列表里这一类型的行多出的按钮
        get label() { return t('xxx.component.envMapping'); },
        fn: 'showXxxEnvMapping'                       // window 上的函数名，点击时调用 window[fn](组件 id)
    }]
});
```

- 登记的类型插在「其他」之前，按登记顺序排；`value` 已存在（内置类型或已登记）时忽略。
- `label`、`urlHint`、`urlPlaceholder` 都是已翻译的文字。写成 getter 时，切换语言后会跟着变。
- 没带 `urlHint` 就不显示提示；没带 `urlPlaceholder` 就用通用占位。内置的 Harbor、Docker Registry V2 的提示和占位不受影响。
- `authFields`：选「手动填写」认证、且认证类型匹配时，这些输入框排在内置认证字段后面；切换组件类型或认证类型时跟着出现、消失。
  - 保存时值（去掉首尾空格）并入 `authConfig[name]`；`required` 为真时为空就标红、不提交。
  - 编辑时按 `authConfig[name]` 回填，所以不要放密钥：后端只对内置的密钥字段脱敏，扩展字段会原样回填到页面上。
  - `name` 不要和该认证类型的内置字段重名（如 `token` 认证下的 `token`）。
  - 关联凭据时不显示、不收集这些字段，扩展要自己从凭据里取（例如约定用「账户密码」类型的用户名）。
  - 后端要确认 `ComponentAuthTypes` 允许该认证类型保存这个键，否则会被过滤掉。
- `rowActions`：按钮（`btn-secondary`）只出现在这一类型的行上，排在「检测」之后、「编辑」之前（镜像仓库行的「设为默认」也在这个位置）。
  - `fn` 必须是合法的函数名，否则不显示该按钮；弹窗等界面由扩展自己实现。
  - 只放这一类型常用的操作；危险操作不要放这里。
- 登记的类型不是镜像仓库类组件，不支持「默认镜像仓库」。

### 前端扩展点：站内信类型（`registerInboxMessageType`）

社区版「我的消息」页只认流水线（`pipeline`）、系统（`system`）两种消息类型。扩展发了别的类型的站内信时，在扩展脚本里登记，类型筛选和列表的类型列才会显示它的名称：

```js
if (typeof registerInboxMessageType === 'function') {
    registerInboxMessageType('approval', 'inbox.type.approval'); // msgType 值、名称的文案 key（放在扩展自己的 messages.json）
}
```

- 类型筛选末尾追加一项，文案随界面语言切换；同一类型重复登记只保留一项，内置类型忽略。
- 没登记的类型，列表里按原值显示。
- 企业版的审批扩展（`ext/deploy/approval.js`）用它登记 `approval`。
- 只管前端的下拉、列表和提示。「测试连接」由后端的 `ComponentTypeProvider` 实现。
- 没有扩展登记时，下拉、认证字段和列表行操作都不受影响。扩展停用后，已保存的这类组件在编辑时保留原值，标为未知类型。

## 3. 测试

```bash
mvn -B verify                                          # 全部 Java 测试，和 CI 的 test 任务一致；前端测试见下文
mvn -B test -pl core -Dtest=SomeServiceTest    # 只跑一个测试类
```

- 测试在 `core/src/test`，按 `common` / `config` / `integration` / `service` / `spi` / `web` 分目录，不依赖外部 MySQL。
- `spi/CoreDoesNotDependOnCommercialCodeTest` 是守护测试：核心源码里出现商业代码的引用就失败。新增代码不要引用核心以外的模块。
- `web/snapshot/ApiJsonSnapshotTest`（企业版 `EeApiJsonSnapshotTest`）是接口 JSON 快照：用和线上相同的 Spring Boot 配置（`config/application.yml` 和程序内置默认值 `config/OpsflowDefaultProperties`）把全部实体和 DTO、常见值类型、请求体、错误响应序列化，和 `src/test/resources/snapshot/` 下的快照逐字比较，防止升级 Spring Boot / Jackson 或改 JSON 配置时接口输出悄悄变化。失败时完整输出在 `target/api-json*.actual.txt`。确实要改变接口输出时，用 `-Dsnapshot.update=true` 重新生成快照（如 `mvn -B test -pl core -Dtest=ApiJsonSnapshotTest -Dsnapshot.update=true`），并在 UPGRADE 里写明。
- 后端是 Spring Boot 4：Servlet、注解等用 `jakarta.*`（如 `jakarta.servlet.*`、`jakarta.annotation.PostConstruct`），不要用 `javax.servlet.*`、`javax.annotation.*`，扩展代码同样如此。
- `/api/**` 地址结尾多一个斜杠（如 `/api/pipelines/`）按去掉斜杠的地址处理（`web/config/TrailingSlashCompatConfig`），新接口不用自己处理。
- 接口 JSON 由 Spring Boot 的 Jackson 3 输出；业务代码（调用外部接口、存库的 JSON 等）用 Jackson 2（`com.fasterxml.jackson.databind`）。需要和接口格式一致的地方（审计摘要、`/error` 的 JSON）注入 Spring 的 `tools.jackson.databind.json.JsonMapper`，不要自己 `new ObjectMapper()`。

CI（`.github/workflows/ci.yml`）只手动运行：推送、打 tag、提 PR 都不会自动触发，需要时在 Actions 页 → ci → Run workflow，选分支或 tag。选分支只做检查和试构建；选 `v*` tag 才发布镜像和 Release。选分支时 image 只等 lint，和 test、frontend 同时跑；选 `v*` tag 时由 image-release 构建并推送，它和 release 都要等 lint、helm、test、mysql、frontend 全部通过，镜像推送成功、Release 建好后再由 chart 推送 Helm chart。每个任务都设了超时（lint、helm、frontend、chart 10 分钟，mysql 20 分钟，test 30 分钟，image 60 分钟），卡住时不会等满 GitHub 默认的 6 小时：

| 任务 | 内容 |
|---|---|
| lint | `scripts/dev/check-version.sh`（版本号一致性，含 Helm chart 的 version / appVersion）、`scripts/dev/check-mysql.sh`（自带 MySQL 的版本和启动参数，见下文「MySQL 版本」）、`scripts/dev/check-package-deploy.sh`（部署包）、`scripts/dev/check-package-offline.sh`（离线安装包，先由 `scripts/release/docker-classic-store.sh` 把运行机的 Docker 改成经典镜像存储）、`shellcheck`（`scripts/` 下的 `.sh`，error 级别为门禁）、`hadolint`（`Dockerfile`） |
| helm | `scripts/dev/check-helm.sh`：`helm lint`、各组测试 values（`deploy/helm/tests/`）渲染、预期失败的配置、Pod Security `restricted` 检查、kubeconform 按 Kubernetes API schema 校验。helm、kubeconform 固定版本并核对 sha256 |
| test | `mvn -B -ntp verify`（JDK 17）；选 `v*` tag 运行时先检查 tag、pom 版本与 `VERSION` 一致。`~/.m2/repository` 用 `actions/cache` 缓存，key 是所有 `pom.xml` 的哈希，没命中时按前缀恢复最近一次的缓存（发版改版本号后不会从零下载）；`MAVEN_OPTS` 里调大了下载遇到 429 / 503 时的重试次数和间隔 |
| mysql | 打 jar 后跑 `scripts/dev/check-mysql-smoke.sh`：起临时 MySQL 容器，跑 Flyway 迁移并启动程序，健康检查通过才算过。场景：compose 自带的 MySQL 新装；MySQL 8.0 的数据卷（`mysql:8.0.46` + 8.0 的启动参数）换成 compose 自带的 MySQL 打开；外部 MySQL（compose 里的版本和 8.0）。私有仓库用企业版 jar 跑同一个脚本 |
| frontend | `node scripts/dev/run-frontend-tests.js --shard <i>/3`（Node 24，用 GitHub runner 镜像里预装的 Chrome），按测试文件分 3 份、3 台机器同时跑；失败时按份上传截图（`frontend-test-screenshots-<i>`）。私有仓库的 runner 只有 2 核，`node --test` 同时跑「核数 - 1」个文件，不分片时基本串行、约 5 分钟 |
| image | 选分支时运行：构建程序镜像和体验镜像（只构建 amd64，验证能构建，不推送）。jar 先在 runner 上打好：`~/.m2/repository` 用和 test 相同的 key 恢复缓存（只恢复不保存，由 test 保存），`mvn package` 后以 `JAR_SOURCE=prebuilt`、`--build-context opsflow-jar=app/target` 交给 Dockerfile，镜像里不执行 mvn，不会因为发版改版本号而从 Maven Central 全量下载依赖（在镜像里编译容易被限流 429）。日志里打印打包前后本地仓库的大小，差值接近 0 说明缓存命中。Dockerfile 不传 `JAR_SOURCE` 时仍在镜像里编译，源码目录直接 `docker build` 不受影响 |
| image-release | 选 `v*` tag 时运行：构建双架构并发布。和 image 调用同一份 `.github/workflows/image.yml`，jar 的来源同上（jar 与 CPU 架构无关，两个架构用同一个） |
| release | 只在选 `v*` tag 运行时执行：打包 jar，生成三个部署包，上传到该 tag 的 GitHub Release |
| offline | 只在选 `v*` tag 运行时执行，等 image-release 和 release：拉取刚发布的 `ghcr.io/<owner>/opsflow:<版本>`，由 `scripts/release/package-offline.sh` 生成四个离线安装包（Docker Compose 单机 / docker 单服务 × amd64 / arm64，各带 `.sha256`），上传到该 tag 的 Release。四种并行，一种失败不取消其他种；失败时在 Actions 页只重跑失败的那一种即可，包名固定，同名附件会被覆盖。只拉取和 `docker save`，amd64 运行机也能打 arm64 的包 |
| chart | 只在选 `v*` tag 运行时执行，等 image-release 和 release：`helm package` 后由 `scripts/release/push-chart.sh` 推送到 `oci://ghcr.io/<owner>/charts/opsflow`：ghcr 偶尔对刚写入的清单读回 404（报 `failed to perform "Tag" on destination ... not found`，清单已推上去、只差 tag），所以失败时对同一个包重试，最多 5 次、间隔 10/20/30/40 秒，推完再按版本号拉一次核对；这个错误不要靠重跑任务补救，重跑会重新打包得到新的 digest。chart 包 `opsflow-<版本>.tgz` 和 `.sha256` 也上传到该 Release。第一次推送后 ghcr 上的 `charts/opsflow` 包默认私有，要在 GitHub 网页的包设置里改为公开 |

### MySQL 版本

compose 一体部署、离线包、体验镜像、根目录开发用的 `docker-compose.yml` 和 Helm chart 的内置 MySQL 都用同一个固定小版本，以 `scripts/release/package-offline.sh` 的 `DEFAULT_MYSQL_IMAGE` 为准（当前 `mysql:8.4.13`）。换小版本时把这些地方一起改，`scripts/dev/check-mysql.sh` 会检查是否一致；换 LTS 系列时还要改脚本里的 `MYSQL_SERIES`，并先用冒烟脚本验证原系列的数据卷能升级。

```bash
bash scripts/dev/check-mysql.sh                                     # 静态检查：版本一致、没有 8.4 已删除的启动参数等
mvn -B -ntp -DskipTests package
JAVA=/path/to/jdk17/bin/java bash scripts/dev/check-mysql-smoke.sh --jar app/target/opsflow.jar            # 全部场景，约 3～5 分钟
bash scripts/dev/check-mysql-smoke.sh --jar app/target/opsflow.jar upgrade                                  # 只跑 8.0 数据卷升级
bash scripts/dev/check-mysql-smoke.sh --jar app/target/opsflow.jar bundled:mysql:8.4.14                     # 换一个镜像试 compose 的启动参数
```

冒烟脚本只建名字带 `opsflow-mysqlsmoke-<进程号>` 的容器和卷，结束时全部删除，端口只绑 127.0.0.1 的随机端口，不影响本机其他环境。

### 前端测试（`scripts/dev/run-frontend-tests.js`）

在真实浏览器（本机的 Chrome / Chromium，headless）里加载页面脚本，用模拟的键盘、鼠标操作验证交互，例如通用弹窗的 Esc 关闭、焦点归还、未保存内容确认。不需要 npm install，也没有 `package.json`：测试运行和断言用 Node 内置的 `node:test` / `node:assert`，浏览器经 Chrome DevTools 协议（`--remote-debugging-pipe`）控制。

```bash
node scripts/dev/run-frontend-tests.js                       # 全部前端测试
node scripts/dev/run-frontend-tests.js core/src/test/js/modal.test.js   # 只跑一个文件
node scripts/dev/run-frontend-tests.js --headed              # 显示浏览器窗口，调试用
node scripts/dev/run-frontend-tests.js --shard 1/3           # 按文件分 3 份，只跑第 1 份（CI 分片用，需要 Node 20.5 及以上）
CHROME_BIN=/path/to/chromium node scripts/dev/run-frontend-tests.js     # 指定浏览器
OPSFLOW_FRONTEND_TEST_LANG=en-US node scripts/dev/run-frontend-tests.js  # 指定浏览器语言（navigator.language），默认 zh-CN，不跟随系统
```

退出码：`0` 全部通过（标了 `todo` 的已知问题不算失败），`1` 有用例失败，`2` 环境问题（Node 低于 20、找不到浏览器）。判断结果看最后的汇总行（`ℹ fail 0`）和退出码：Node 自带的 spec 输出会把失败的 `todo` 用例也列在末尾的「✖ failing tests」里，这些条目带 `⚠` 和 `# <todo 说明>`，属于已登记的已知问题，不是这次的失败。用例失败时，报错后面附页面里的未捕获异常和 `console.error`，并截图到 `OPSFLOW_FRONTEND_TEST_ARTIFACTS`（默认是系统临时目录下的 `opsflow-frontend-test`）。

每个测试文件跑完会关浏览器、删掉浏览器的临时目录（系统临时目录下的 `opsflow-frontend-chrome-*`）。Chrome 主进程退出后，Linux 上它的子进程（zygote、renderer、网络服务等）还会活一会儿并继续往这个目录写，所以删除前先用 `pgrep -f` 等命令行里带这个目录的进程都退出（最多 5 秒，超时就强杀这些进程），删完再确认目录没被重新建出来；没有 `pgrep` 的环境跳过这一步等待，只靠删除重试。仍然删不掉时只打一行 `[frontend-test] 删除浏览器临时目录失败（不影响测试结果）` 警告（附上仍在用这个目录的进程），不算失败。收尾（关浏览器、删目录）出任何问题都会照样关掉静态服务、结束测试进程，不会卡住；浏览器启动后初始化失败时，也会先关掉已启动的 Chrome 再报错。测试框架自己的测试在 `scripts/dev/frontend-test/test/`，和页面测试一起跑。

写测试：

- 测试放在模块的 `src/test/js/` 下，文件名 `<被测功能>.test.js`；测试页面放在同级的 `fixtures/`，按 `/__test__/<模块目录名>/<文件>` 访问（核心是 `/__test__/core/`；模块目录名是 `core` 时用上一级目录名，企业版 `ee/core` 是 `/__test__/ee/`）。核心静态资源按线上路径访问（如 `/js/core.js`），扩展页面在 `/ext/<扩展 id>/`。
- fixture 是普通 HTML，按 `dashboard.html` 的顺序引入被测脚本，不改业务代码。`core.js` 加载后会请求 `/api/auth/user`、失败时跳登录页，所以 fixture 最前面要把 `window.fetch` 换成测试桩，见 `core/src/test/js/fixtures/modal.html`。
- 用 `scripts/dev/frontend-test/suite.js` 的 `suite(名称, fixture 路径, ({ test }) => { ... })` 登记用例：一个文件共用一个浏览器，每个用例开始前重新打开 fixture。`page` 提供 `eval`（在页面全局作用域执行表达式）、`press` / `type` / `click`（浏览器生成的真实事件，`isTrusted` 为 true）、`waitFor`（轮询等条件成立，不要写固定的 sleep）。
- 扩展模块和测试框架不在同一个仓库时（例如框架作为 submodule 引入），不要按相对层级写死 `suite.js` 的路径：在模块的测试目录里放一个入口文件，按目录逐级向上查找框架，测试都经它引用。
- 用例名用中文写清行为。已经知道、但这次不修的问题，写成复现用例并标 `{ todo: '原因和修复分支' }`：CI 不因它失败，修复时去掉 `todo`，它就成了回归测试。

### 本地按 CI 环境跑（`scripts/dev/ci-local.sh`）

有些问题只在 CI 的 Linux 上出现，在 macOS 上跑不出来。例如 Linux 上的字体比 macOS 窄，「拉取代码 · 2s」在 macOS 约 73px、在 Linux 约 61px，前端用例在 macOS 全部通过，到 CI 上却稳定失败。推发版 PR 分支（`publish/v<版本>`）、往 dev-ee 合入之前，用这个脚本在容器里按 CI 环境先跑一遍。只需要 Docker，不用本机装 JDK、Node、Chrome。

**日常只跑与改动相关的测试文件**，每个文件在 Apple 芯片的 Mac 上约半分钟：

```bash
scripts/dev/ci-local.sh --test core/src/test/js/pipeline-stage-label-tiers.test.js   # 只跑指定的前端测试文件（可写多个 --test）
scripts/dev/ci-local.sh --ref be49a7b --test core/src/test/js/pipeline-stage-label-tiers.test.js   # 测试指定提交，不测工作区
scripts/dev/ci-local.sh --artifacts ./ci-shots --test <文件>   # 前端测试失败截图存到这个目录
scripts/dev/ci-local.sh lint                 # check-version.sh + shellcheck + hadolint，改了脚本或 Dockerfile 时跑
scripts/dev/ci-local.sh helm                 # Helm chart 检查（在本机跑，需要本机装 helm、ruby），改了 deploy/helm 时跑
scripts/dev/ci-local.sh --rebuild --test <文件>   # 重新构建镜像（把 Chrome 更新到当前 stable）
```

**全量很慢，一般交给 GitHub CI**。在 Apple 芯片的 Mac 上实测，前端（5 个检查加全部前端测试）约 21 分钟，后端 `mvn verify` 要 20 分钟以上。只在确实需要时才在本地跑：

```bash
scripts/dev/ci-local.sh frontend             # 前端：5 个 check-*.js + 全部前端测试，约 21 分钟
scripts/dev/ci-local.sh backend              # 后端：mvn -B -ntp verify，20 分钟以上
scripts/dev/ci-local.sh                      # 全部：lint + helm + frontend + backend（不带参数时的默认行为）
scripts/dev/ci-local.sh --cpus 2 frontend    # 容器只用 2 核（前端测试同时跑 1 个文件），默认 4 核
```

- **测试对象**：默认测试当前工作区，包括已跟踪的文件和未被 `.gitignore` 忽略的新文件，未提交的改动也算在内。`--ref <提交>` 用 `git archive` 导出那个提交来测。
- **各项与 CI 的对应关系**：
  - `check-version`：`scripts/dev/check-version.sh`。
  - `shellcheck`：`scripts/` 下以 error 级别为门禁（公开仓库 CI）；开发分支里另查 `ee/repo/scripts/`，以 warning 级别为门禁（企业版 CI）。
  - `hadolint`：用 CI 同款镜像 `hadolint/hadolint:v2.12.0-debian`，阈值 warning，检查 `Dockerfile` 和 `ee/repo/Dockerfile`。
  - `helm`：`scripts/dev/check-helm.sh` 和企业版的 `ee/repo/scripts/check-helm.sh`，与两个 CI 的 helm 任务相同。容器镜像里没装 helm，这一项在本机跑；本机没装 kubeconform 时跳过 schema 校验（CI 里会跑）。
  - `前端检查`：5 个 `check-*.js`。
  - `前端测试`：`node scripts/dev/run-frontend-tests.js`。有 `ee/core/` 时两者都带 `--ext-module ee/core`，与企业版 CI 的 `check-frontend.sh` 一致。
  - `后端`：`mvn -B -ntp verify`，`MAVEN_OPTS` 的下载重试参数与 CI 相同。CI 里只在选 tag 运行时才跑的 tag / VERSION 一致性检查不跑。
  - 每项单独开一个容器。最后一行是汇总，写明每项通过或失败和用时；有任何一项失败，退出码为 1；参数或环境问题，退出码为 2。
- **环境**：镜像按 `scripts/dev/ci-local/Dockerfile` 构建，对齐 GitHub 的 `ubuntu-latest`：
  - 平台和用户：固定 `linux/amd64`，以 uid 1001 的普通用户运行。
  - 写死版本：Ubuntu 24.04（`ubuntu:noble-20261110.1`）、Node 24.23.0、Temurin JDK 17.0.21.1+2、Maven 3.9.16，安装包都校验 sha256 / sha512。
  - Chrome：用 Google 官方源的 google-chrome-stable，**不能写死版本**，因为官方源只保留当前 stable，旧版本下架后就装不上。实际版本在构建时记进镜像，每次运行时打印在开头的「环境版本」里。
  - 浏览器参数：容器里 Chrome 经包装脚本加 `--no-sandbox --disable-gpu --disable-dev-shm-usage --no-zygote` 启动。非 root 时不加 `--no-sandbox` 会报 `Zygote cannot be disabled if sandbox is enabled`。这几个参数不影响排版。
  - 中文字体：没有特意安装，只有 Chrome 依赖带进来的字体，与已复现的 CI 失败表现一致。
- **CPU 核数和并发（`--cpus`）**：`node --test` 同时跑的测试文件数是可用核数减 1，每个文件开一个 Chrome。不限制时容器能看到 Docker 的全部核数，例如 8 核就同时开 7 个 Chrome；在 amd64 模拟下它们互相抢 CPU，单个用例会被拖到几分钟，结果像卡住、超时一样。所以脚本用 `--cpuset-cpus` 把容器限制在 `--cpus` 个核上，默认 4 核（同时跑 3 个文件），与 GitHub `ubuntu-latest` runner 的 4 核一致，超过 Docker 的核数时按 Docker 的核数算。仍然慢或偶发超时时调小，例如 `--cpus 2`。这个限制对所有项都生效，后端 `mvn verify` 也用这几个核。
- **镜像和缓存**：
  - 镜像名是 `opsflow-ci-local:<Dockerfile 内容哈希前 12 位>`，Dockerfile 不变就不重建。改了 Dockerfile 会生成新 tag，旧 tag 不会自动删，用 `docker image ls opsflow-ci-local` 查看，再手动 `docker rmi`。
  - Maven 本地仓库缓存在具名 volume `opsflow-ci-local-m2`，第一次跑后端要下载依赖，之后复用。要清空就执行 `docker volume rm opsflow-ci-local-m2`。
  - Chrome 版本不会自动更新：只要 Dockerfile 不变，就一直用第一次构建时的版本。CI 换了新版 Chrome 后，用 `--rebuild` 跟上。
- **不改工作区**：源码只读挂载进容器，先拷到容器内的临时目录再跑。`target/` 等构建产物随容器删除，跑完 `git status` 不会多出文件。
- **注意事项**：
  - Apple 芯片的 Mac 上，amd64 容器走模拟（Rosetta / QEMU）运行，比本机慢很多；首次构建镜像也要几分钟。
  - **本地通过不等于 CI 一定通过**：Maven Central 限流（429）、GitHub 服务波动、偶发超时这类网络和平台问题拦不住；`ubuntu-latest` 的 runner 镜像和 Chrome 版本也会随时间变化。
  - 镜像构建和后端测试都需要能访问外网（Ubuntu 源、Google 源、nodejs.org、GitHub、Maven Central）。
  - 只支持开发分支和公开仓库的目录布局，不支持私有仓库布局（`community/` submodule）。私有仓库布局的检查按 `ee/repo/docs/SPLIT_RUNBOOK.md` 做。

## 4. 版本号检查（`scripts/dev/check-version.sh`）

版本号只在根目录 `VERSION` 里人工维护。`check-version.sh` 检查各处与它一致，CI 的 lint 会跑，本地也可以直接跑（只读）：

```bash
scripts/dev/check-version.sh
```

检查 `VERSION` 格式、父 POM 的 `<revision>` 与 `VERSION` 相同且各模块版本写 `${revision}`、`Dockerfile` 的 `ARG OPSFLOW_VERSION` 不写具体版本、本项目镜像引用（如 compose 的默认镜像 `opsflow:x.y.z`）的版本与 `VERSION` 相同。升级说明 `docs/UPGRADE.md` 和 `docs/licensing/` 里的版本号不检查。

## 5. 前端检查脚本（`scripts/dev`）

公开仓库的 CI 不跑这几个脚本（企业版私有仓库的 CI 会跑），**改前端后提交前自己跑一遍**。都是只读检查，不改文件，有问题时退出码为 1：

```bash
node scripts/dev/check-i18n.js
node scripts/dev/check-html-escape.js
node scripts/dev/check-routes.js
node scripts/dev/check-required-mark.js
node scripts/dev/check-global-names.js
```

| 脚本 | 检查什么 |
|---|---|
| `check-i18n.js` | 中英文文案的 key 一一对应；列出各文件剩余的硬编码中文行数（`-v` 打印具体行，`--strict <文件>` 要求指定文件不能有硬编码中文）；中文文案按 `scripts/dev/copy-rules.json` 检查术语和标点（禁用词如「商业版」「钥匙串」「模板」「Job」，中文后用全角冒号，中英文之间加空格），确需例外的 key 写进该文件的 `allow` 并注明原因 |
| `check-html-escape.js` | 拼进 HTML 的表达式是否都转义了：模板字面量里的 `${...}`、和 HTML 字符串用 `+` 拼接的表达式。`escapeHtml(...)`、`encodeURIComponent(...)`、数值、字面量等视为安全。另外两条：`showModal`、`openInstancePanel` 这类约定由调用方转义的接口，参数不含标签也按 HTML 检查（接口登记在脚本的 `HTML_SINK_CALLS`）；内联事件属性（`onclick="..."` 等）里的参数要写成 `${escapeHtml(JSON.stringify(x))}`，`'${escapeHtml(x)}'` 挡不住引号跳出 JS 字符串，引号里只允许数字类属性 |
| `check-routes.js` | 以 `js/routes.js` 为准，核对路由表本身、`dashboard.html` 的菜单和区块（`menu: false` 的页面不能有菜单项）、标题文案、loader 函数、`DashboardController` 的转发路径 |
| `check-required-mark.js` | 必填项的标签带 `${REQUIRED_MARK}`，输入框带 `required`（或 `aria-required="true"`），星号、`required` 和提交时的校验一致 |
| `check-global-names.js` | 不同脚本的顶层 `function` / `let` / `const` / `var` / `class` 不能同名。页面脚本共用一个全局作用域，同名函数会被后加载的悄悄覆盖（企业版扩展脚本和核心脚本之间尤其要注意），同名的 `let` / `const` 会让后加载的脚本报错 |

`-v` 都可以打印更多细节。`ext-modules.js` 是这几个脚本共用的辅助模块，用来找带扩展页面的模块，社区版里不用管。

写前端时的约定：

- 界面文字都放到 `js/i18n/` 的中英文文案里，不要在页面里写死中文。
- 拼进 HTML 的变量用 `escapeHtml(...)` 转义；确实已经是安全 HTML 的变量，变量名以 `Html` 结尾。
- 弹窗底部的「确定」已经防重复提交；其他会发写请求的按钮（行操作、弹窗正文里自己画的按钮、页面上的保存 / 测试按钮）用 `utils.js` 的 `runExclusive(key, fn, button)` 包起来，key 带业务前缀和 id（如 `'deploy-task:' + id`），同一 key 进行中时再点直接忽略。
- 编辑表单的下拉框，当前值可能已停用或已不存在（不在选项列表里）时，用 `utils.js` 的 `keepSelectValue(select, value, text, state)`（拼 HTML 时用 `keptOptionHtml`）补上原值并选中，文案用 `common.optionDisabled` / `common.optionMissing`；不要让浏览器默认选中第一项或空项，否则保存时会悄悄换掉。
- 弹窗先显示、内容（步骤、模块行等）随后异步加进来时，把加载过程包进 `utils.js` 的 `withFilling(el, fn)`，保存（onConfirm）开头用 `isFilling(form)` 检查，还在加载就提示 `common.stillLoading` 并返回；不要只靠禁用「确定」按钮，表单里按回车也会提交。
- 接口返回 401（会话过期）由 `core.js` 统一跳登录页，页面里不用单独处理。列表接口失败时用 `utils.js` 的 `renderListLoadFailed(tbody, 列数, 原因)` 显示「加载失败：原因」（原因取 `await handleApiError(response)` 或 `error.message`），不要落到「暂无数据」；「暂无数据」「加载中」这类整行提示用 `renderTableMessage(tbody, 列数, 文字)`。
- 表单校验不通过时，用 `utils.js` 的 `markFieldInvalid(控件, 原因)` 把出错字段标红（红框 + 字段下方原因，并聚焦），用户改了这一项自动去掉；重新校验前先 `clearFieldInvalid(表单)`。列表分页用 `renderPaginationBar(页码, 总页数, 总条数, '翻页函数名', 附加 HTML)` 和 `renderPageSizeSelect(当前条数, '改条数函数名', 可选条数)`，不要在模块里另写一套。
- 页面里的配置表单写在 `<form>` 里（不用 `<form>` 的配置区加 `data-dirty-scope` 属性），用户改过还没保存时切换语言不会重新加载覆盖输入；判断有没有改动用 `core.js` 的 `isRootDirty(容器)`，以当前值为基线清掉改动标记用 `resetRootDirty(容器)`（弹窗的 Esc 未保存确认用的是同一套）。
- 一个页面里有多个视图（列表 / 表单 / 详情）时，用地址的查询参数区分（如 `/xxx?id=5`、`/xxx?view=new`）：视图之间切换用 `history.pushState({ section }, '', 地址)`，页面的 loader 进入时按 `location.search` 决定显示哪个视图；浏览器前进后退会重新调用 loader。站内信 `linkPath` 和页面里的 `<a href>` 可以带参数，由 `navigateToHref(地址)` 切过去并保留参数。点菜单离开带参数的地址会新增一条历史记录。
- 页面里有较长的编辑表单时，在页面区块（`.content-section`）上加 `data-confirm-leave`：表单有未保存的改动时，点菜单、站内链接、站内信，浏览器前进后退，关闭 / 刷新标签页前都会先确认。页面自己切视图（如表单「取消」回列表）前用 `await confirmLeaveActiveSection()` 询问，返回 `false` 时留在原处。
- 必填项的标签写成 `<label>文字${REQUIRED_MARK}</label>`；后端也要按同样的规则校验（`RequiredFields`），空值返回 400「X不能为空」。
- 颜色用 `css/` 里已有的变量，不要写死色值。

改了 `scripts/` 下的 shell 脚本，提交前跑一下 `shellcheck`；改了 `Dockerfile`，跑一下 `hadolint`。

## 6. 数据库变更

- 加一个新的 Flyway 版本文件：`core/src/main/resources/db/migration/V<N>__<说明>.sql`，`N` 接着现有的最大版本号。
- **只增不删**：加表、加列、加数据，不删表、不删列、不改列的含义；已发布的版本文件不能修改。原因见 [ARCHITECTURE.md「数据库迁移」](ARCHITECTURE.md#4-数据库迁移)。
- 在 [UPGRADE.md](UPGRADE.md) 的「未发布」段落（没有就在最新版本上面加一节）写清楚这次的库变化和回退方式。

## 7. 提交规范

- 提交信息格式：`<类型>(<范围>): <中文说明>`，范围可以省略。常用类型：

  | 类型 | 用途 |
  |---|---|
  | `feat` | 新功能 |
  | `fix` | 修复问题 |
  | `docs` | 只改文档 |
  | `style` | 不影响行为的样式、格式调整 |
  | `refactor` | 不改行为的重构 |
  | `perf` | 性能优化 |
  | `test` | 只改测试 |
  | `build` | 构建、镜像、CI |
  | `chore` | 其他杂项（脚本、依赖等） |

  范围按改动的部分写，如 `ui`（前端）。例：`feat(ui): 节点列表加重置指纹按钮`、`fix: 节点修改不带 host 时不再清掉主机指纹`。
- 一个提交只做一件事；说明写清楚改了什么、为什么改。
- 影响接口、配置或数据库的改动，同时更新 [UPGRADE.md](UPGRADE.md) 和对应的使用文档。
- 不要提交 `.env`、`data/`（含 `secret.key`）、`logs/`，也不要在代码、日志、提交信息里写密码、Token、密钥。
- 提交前确认：`mvn -B verify` 通过；改了前端的，第 5 节的 `check-*.js` 和前端测试（`run-frontend-tests.js`）通过。
