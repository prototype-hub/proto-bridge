# 源码与发行发布指南

## 许可证与分发边界

项目有权授予的原创贡献采用 [Apache-2.0](../../LICENSE)，允许商业使用、修改和闭源分发，但须遵守适用的许可证、版权/NOTICE 保留、修改标记和专利条款；许可证不授予商标使用权。第三方组件保持各自许可，不可用项目许可证覆盖。详情以[官方完整条款](https://www.apache.org/licenses/LICENSE-2.0)为准。

源码权属、雇主/贡献者授权与参考实现的可分发范围由维护者核实；项目选择许可证不替代这些事实确认。用户/客户上传内容也不自动归入项目许可。

## 公开源码导出

在仓库根目录执行：

```bash
python3 tools/export-source.py
# 或指定一个不存在、位于源目录外的新目录：
python3 tools/export-source.py --output /tmp/proto-source-review
```

以已复核的干净社区源码副本为输入。新增公开模块或文档时，须在 `open-source-export.json` 中逐项登记。允许递归的目录仍可能包含未跟踪文件，发布前按路径和 SHA-256 核对清单与候选源码的差异。

导出只选取 `open-source-export.json` 明确允许的源码、配置与公共文档，不依赖 `.git`。它拒绝符号链接、源目录内部/祖先输出位置及覆盖已有目录；不复制 `.env`、本地配置、运行数据、依赖/构建产物、IDE 文件、内部审计证据、截图或测试追踪。`SOURCE_MANIFEST.json` 记录每个文件的 SHA256 和大小，并记录有限敏感模式扫描的范围。

导出前后均检查敏感模式，并递归校验全部选中文档的本地链接已选入导出。扫描并不证明无所有秘密/无漏洞/已完成权属核实；正式公开前仍需人工审阅清单与实际文件。若引入旧 Git 历史，需要额外审查完整历史；不要将旧 `.git` 或本地目录整包上传。

## 后端发行物

开发构建的模块 JAR 附 `META-INF/LICENSE`、`META-INF/NOTICE`，普通 `test/package` 不要求在线收集许可证。正式分发需 Python 3，运行：

```bash
./mvnw -B -ntp clean verify -Prelease-audit
python3 tools/verify-distribution.py
```

release-audit 按实际运行依赖生成 `META-INF/third-party/THIRD-PARTY.txt`、`inventory.json`、`licenses/` 与 `artifacts/`，并打入发行包；许可文本来自本地工件及 `third-party/license-texts/`、`third-party/license-notices/` 中已固定来源与 SHA 的上游原文，缺失时门禁失败。发行检查成功后生成绑定最终 JAR SHA 的 sidecar；Docker 构建要求它与 JAR 匹配，避免陈旧许可清单混入镜像，该摘要绑定不是数字签名。容器在 `/application/legal` 暴露相应材料。复核清单中的适用声明、多许可选择与分发义务，不以 SPDX 名称或“生成成功”替代人工审查。`collectionComplete=true` 仅指收集完成，清单仍保留 `complianceApproved=false` 与逐组件待复核项。

项目的源码公开、JAR、Docker 镜像与整套离线中间件包分别审核；第三方/基础镜像/操作系统包未必都采用 Apache。特别是 Redis 8、Elasticsearch 官方默认发行物的条款应按版本与实际分发模式核对，不推断网络调用会自动改变本应用许可证。

完整手动检查入口是 `bash tools/verify-open-source.sh`，需要 JDK 21、Python 3、Docker、固定版本安全工具及可访问的审计数据源；可传 `-U`，不接受离线参数，因为 CycloneDX 的许可证解析需要在线资源。它在 Maven 构建前检查 Trivy/Gitleaks 的实际 CLI 版本，再执行工具安全测试、完整 Maven 发行审计、发行包法律字节与覆盖率检查，并扫描拟公开的导出目录，有 Git 时另扫历史；无 Git 时不会声称覆盖历史。版本由 `tools/security_tools.py` 统一定义，安装入口为 `bash tools/install-security-tools.sh /absolute/private/tool-directory`，仍须按提示加入 PATH；版本匹配不代替安装归档的官方 checksum 校验。设置 `PROTO_RUNTIME_PLAYWRIGHT_DIR` 可额外执行真实 Playwright CLI 生命周期探针，未设置时明确跳过；这些探针不替代实际平台业务演练。工具/漏洞库不可用必须记录为未验收，不能用跳过标记当通过。

漏洞扫描入口为 `bash tools/check-dependency-vulnerabilities.sh`，遵循固定 Trivy 版本的[官方默认数据库仓库顺序](https://github.com/aquasecurity/trivy/blob/v0.75.0/pkg/db/db.go)，包括官方 GCR mirror 与 GHCR，不将其限定为单一仓库；数据库 schema、更新时间与 OCI 摘要仍由 Trivy 正常校验，不跳过更新。扫描使用自有空配置，不读取本地 `.trivyignore`，剥离继承的 `TRIVY_*` 策略环境，避免 `IGNORE_UNFIXED`、`SKIP_DB_UPDATE` 等无意放宽；`TRIVY_CACHE_DIR` 单独作为缓存位置传入，普通代理与 CA 环境仍保留。门槛维持 HIGH/CRITICAL，不将“存在未修复版本”当作忽略依据。

扫描先取得 `target` 内的独占锁，再撤销旧结果；另一扫描占用时直接失败，不清除对方正在生成的结果。它使用私有 SBOM 快照和临时输出，拒绝空/损坏/身份不符的报告、扫描中变化的输入和符号链接。仅完整扫描才发布 `target/vulnerabilities.json`，最后发布 `target/vulnerabilities-receipt.json`；两文件均为 `0600`。收据绑定 SBOM/报告 SHA-256、工具版本、时间、HIGH/CRITICAL 数量及扫描后观察到的本地数据库元数据。使用结果时须同时核对这两个摘要；该本地收据不是签名，也不证明其他 JAR 或镜像已通过。删除/修改 SBOM 或报告后须重扫，旧结果不能沿用。

零命中返回 0、收据 `status=passed`；完整扫描发现高危返回 1、收据 `status=failed` 并保留有效 JSON，便于处置；下载、运行或报告校验失败返回非零且不发布最终报告/收据。手动检查可先运行 `python3 tools/test_security_gates.py` 验证错误工具、部分输出、并发和中断边界；这些隔离 fake CLI 测试不代表真实漏洞库或依赖扫描通过。

## 干净源码与运行验证

在新导出的源码目录安装依赖并构建，避免复用工作区中的 `target`、本地配置或运行数据。后端使用 Maven Wrapper 和 JDK 21；配套前端按其锁文件安装后执行生产构建。导出清单验证源码范围，构建和运行检查分别验证产物，两者不能互相替代。

完成后端构建后执行：

```bash
python3 tools/verify-runtime.py --jar bootstrap/target/bootstrap-1.0.0.jar --report /tmp/proto-runtime-report.json
# 同时验证已经完成生产构建的配套前端：
python3 tools/verify-runtime.py --jar bootstrap/target/bootstrap-1.0.0.jar --frontend-dir /path/to/proto-bridge-ui --report /tmp/proto-runtime-ui-report.json
```

工具仅创建和销毁自身隔离资源，覆盖独立 JAR 运行、重启、双进程容量竞争、联合恢复及可选真实浏览器流程。报告与实际 JAR 和原创 HTML 样本摘要绑定，不能据此推断其他产物、数据库版本或真实 Axure 包也已通过。浏览器环境、原型样本、反向代理、镜像、许可证与当前漏洞库检查仍按实际发行范围分别验收；运行验证不替代 `release-audit`。

联合恢复对账以 [verify-runtime.py](../../tools/verify-runtime.py) 中的 `BUSINESS_TABLES` 和 `TABLES` 为准，按[存储引用清单版本](DATA.md#存储引用清单版本)核验实际结构。发现缺表或未审阅的新业务表即失败。备份前通过现有接口建立非空工作项、人工视口自测、几何锚点、责任分派、活动/撤销人工授权、访问事件及静态/人工文案，文案覆盖READY、EMPTY和LIMIT_EXCEEDED。停写后整库与两套文件根同窗口备份，在新数据库启动应用前比较逐行完整内容摘要、完整创建回执、运维SQL快照和全部文件hash；恢复后再检查当前权限、固定范围、原请求键及访问票据去重。诊断脚本的正向和回滚负向检查不能代替这次完整进程报告，列表和文档也不代表已经验收。

该入口验证当前产物冷启动和当前数据联合恢复，不包含旧JAR到当前版本的schema升级，也不读取生产备份。发行还须从干净源码按锁文件重新安装、构建并执行适用门禁，分别保留实际成功、失败和未执行项；构建成功或恢复通过不能覆盖许可证、漏洞库、素材权属及目标部署的缺口。

## 发行证据

每个候选在内部保留一份记录，列出参与仓库的提交 SHA、扩展装配方式、worker 版本、工具链和配置类别。关联源码清单、JAR 和配套 dist 文件清单的 SHA-256 及最终镜像摘要。分别记录 Mock、真实后端、目标环境的命令、时间、结果和未测项。输入变化后标明受影响的检查并重跑，记录中不写凭据或私有配置值。

## 手动发布门禁

1. 确认源码/贡献与素材公开权利，审阅源码导出清单和敏感配置检查；保留必要版权与许可证。
2. 在所支持 JDK、数据库及部署环境执行 `verify`/release-audit、发行检查与相关接口回归；记录真实失败、未覆盖项和环境。
3. 对当前 SBOM、应用与系统镜像使用实际更新的漏洞数据库检查，并记录扫描时间；旧结果不代表当前安全。
4. 用非生产测试库验证初始化、权限、上传、分享、原型运行、备份恢复和升级边界，再制作可追溯的版本与工件校验值。
5. 设置 [私密安全报告入口](../../SECURITY.md)，公开已知限制；当前目录不预置远端 CI 工作流，不宣称自动流水线已部署。

## 已知产品边界

原型资源以 opaque sandbox 隔离，不能恢复 `allow-same-origin` 来让上传 HTML 读取管理平台存储。复杂 Axure 依赖原生父子 iframe 对象共享的同步能力可能受限，包括播放器页名和初始目录选中；不能声称所有导出包完全兼容。项目成员级数据权限已提供，仍须与通用资源动作取交集；完整 SSO/应用/资产集成不作为已完成能力提供。

贡献步骤见 [CONTRIBUTING](../../CONTRIBUTING.md)，常规验证见 [开发指南](DEVELOPMENT.md)。

## 固定修订演示脚本交付检查

新增脚本只使用既有依赖与授权/回执/JsonCodec边界，发行内容包含单表、内部维护及现有分享下的只读内容。交付前核对13字段、严格标量/未知字段、真实页面/重复访问/有序JSON数据库往返、菜单query/save与项目READ/EDIT（含save-only）、原键读取当前状态和CAS一赢家；并验证非空正常重启/整库恢复、完整工具图、软删除恢复及原子永久清理。公开仅返回三个摘要/七个全文字段，不改变分享设置或创建访客。

后端与前端必须保留精确source/JAR/dist身份，并在真实后端上完成中英文桌面与390px的创建、维护、讲解、分享关闭及深链接路径。针对新能力的定向测试、公开源码导出和有限模式检查不代表完整release gate、Gitleaks历史扫描或部署验收；沿既有完整检查入口执行并保留实际结果。新增表回滚保留，禁止旧写入/清理/恢复工具遗漏数据。

## Project organization release compatibility

Pair the project organization frontend with its backend and current operational tools. Preserve the published project GET array, omitted archive filter meaning all, existing version/recycle query behavior. Pair the cover upload UI and backend: new covers use authenticated project upload/read/remove endpoints; metadata updates preserve existing covers, and legacy external URLs remain readable. Refresh storage exports and use matching operational tools before offline repair: project covers require formatVersion 8 with `coverReferencesChecked=true` and `coverEntries`; older tools reject the new format instead of deleting owned images. New UI explicitly requests active projects. Organization save uses existing project save+EDIT; private favorites use query+READ, including viewers, without new grants or global menus.

Before release, retain evidence for real scoped distinct option/count/page queries beyond200 names, private two-account preferences, save-only editors, CAS/original-key current-state replay, additive old-schema preservation and nonempty restart/whole-database restore. Keep exact candidate JAR/dist hashes and distinguish database tests from actual paired UI/runtime and deployment evidence. Do not describe existing test source or a successful compile as a completed runtime exercise.

## 页面关系与追踪交付检查

核验三张增表的固定范围、真实内容父页、DB COUNT/稳定分页、四类已有来源ID/版本与changed/missing；人工入口不改HTML入口，人工决策不构成正式批准。写路径验证query/READ和save/EDIT交集、锁后撤权、CAS一赢家、原键当前与删除不复活；来源详情不泄露其他页/修订。

由预览“页面资料”进入工作区，完成中英桌面/390px关系维护、引用查看/手工重连移除、决策和固定页返回，核键盘焦点、草稿及未知结果原键恢复。使用最终JAR/dist和真实后端，保留准确制品摘要；fixture浏览器或定向测试不代表全套门禁/目标部署。运行验证器非空图包括有序source_refs、changed/missing及原键；旧schema增表升级另用恢复副本核验。
