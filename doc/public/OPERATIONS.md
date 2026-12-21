# 部署与运维

根 README 提供本地启动、Docker 和 Nginx 示例。Compose 同栈模式使用容器服务名及内部端口；宿主机工具才使用映射端口。首次填入独立 PostgreSQL/Redis/管理员密码，已有数据库卷不会因改环境变量自动改密。

默认数据端口仅绑定 loopback；无认证的 ES 仅作本机开发示例。服务器部署应采用认证/TLS、适当网络隔离和最小端口暴露。若接入外部中间件，覆盖实际地址/认证并用 `docker compose up -d --no-deps proto` 启动应用，避免误启动本地示例服务。

只将反向代理入口暴露给用户；原型 runtime 的 CORS 由后端控制，代理不应增加重复 Access-Control-Allow-Origin。使用 HTTPS，保留 Vue history 回退和正确的 `/api` 剥离语义。

应用、系统图片、原型、上传临时目录需可写并按当前存储配置持久化。备份同窗口数据库、文件、配置和镜像版本；GC日志/堆转储可能含敏感内容，限制访问与保留周期，不公开上传。恢复或升级先在副本核验登录、权限、分享、文件关联与 readiness。

删除资源保留固定 30 × 24 小时，到期即不可从回收站恢复；数据库清理及磁盘删除异步执行，失败会留在持久化队列退避重试。升级时原有已到期墓碑立即符合清理条件。升级前停止全部旧写入及清理节点，先完成同窗口数据库和文件备份，并在隔离副本验证；不能混跑旧无限期保留节点和新清理节点。

应用自动 DDL 不提供破坏性回滚，也不创建数据库/schema。不能只回退 JAR 或删除数据重建代替恢复；停写后恢复同一时间点的数据库与文件，核验后再开放流量。

先根据[存储引用清单版本](DATA.md#存储引用清单版本)核对实际表结构、格式和检查标志。使用同一候选的导出与审计工具，缺表或引用不完整时停止修复。

恢复演练必须停止所有写入副本及可能修改文件的后台进程，再取得数据库与文件副本。恢复到独立数据库和新文件根，核对安装身份、逻辑版本/全部修订/当前指针、分享与创建回执固定的修订、项目与版本的删除状态、预览文件与内容摘要；不能只比较行数。保留 `p_installation`、尚存的 `p_creation_receipt` 和 `p_file_cleanup`，不要因演练重置部署身份或丢弃已提交的文件清理任务。软删仍须备份所有持久化行、成员谱系及全部修订文件，不能仅按 30 天期限从备份清单排除数据。恢复后启动前应严格比对数据库、队列及文件摘要；启动后已到期记录与待办任务会继续清理，只能按本次明确验证的到期对象核对预期差集，不可忽略其他变化。保留项目数和活动版本数应与预期一致；仍保留资源的旧创建键保持冲突，永久清理资源及回执后原键去重终止，新的请求只能经当前权限与容量产生新 ID，不能复活旧 ID 或旧授权。

分享恢复还要核对 fixed/latest 模式、固定目标、revoked 和 configVersion，以及启停、密码和已轮换的密钥状态。latest 分享的空 revisionId 是合法策略，不能按待迁移 fixed 分享自动回填；预检脚本会分别计数，快照脚本输出不含明文凭据的完整分享摘要。恢复副本应验证永久撤销的分享和编辑前的旧凭据仍被拒绝，不能只验证新链接可打开。

可用 [独立进程验证工具](../../tools/verify-runtime.py) 演练隔离测试数据的重启、双进程和联合恢复，调用方式见[开发指南](DEVELOPMENT.md)。演练包含原型更新后的历史/当前修订及其分享和创建回执，另包含已删除的两次修订版本、随后删除的父项目与空项目、保留成员及旧凭据；恢复后核验文件 hash、释放后补位的新 ID、创建重放冲突以及管理/公开入口和旧凭据仍拒绝。另有独立的同 ID 逐项恢复组，与保留墓碑组一起备份；验证父子分别恢复、原创建键不重复扣额、旧凭据保持失效、新预览和分享可用，以及两进程新建/恢复争抢最后名额。独立到期组验证自动清理完整数据库图与文件、旧键去重结束后仅新建 ID、旧凭据仍拒绝；停写窗口另登记仅属于本次演练的已提交待办目录与任务，验证队列及文件共同备份、重启和新库新文件根恢复后的继续处理，只允许该组文件的精确预期差集。覆盖数据库、全部历史原型及本次上传的品牌图片和头像，恢复后核对图片引用与匿名下载内容。它不读取现有库或生产备份，也不替代真实部署中全部系统图片、配置、密钥和完整文件卷的备份策略；实际恢复仍需按原部署配置在副本核验。

升级软删版本前必须停止全部旧写入/清理节点，在副本核对 nullable `deleted_time`、项目和版本占用及保留引用，再配套发布前后端。禁止混跑忽略软删标志或仍立即物理删除的旧版本；历史已经清理的内容无法从增列恢复。按当前权限先恢复已计入名额的原项目，再按当前版本容量逐个恢复版本，保留原 ID 与全部修订；恢复失败先检查30天期限、授权、父项目状态和名额，不手改删除标记。旧内部会话与旧分享仍无效，需重新申请预览或新建分享。未满30天的保留文件仍占用磁盘，到期文件由持久化队列在无引用后异步清理；不将人工删除目录当作释放业务额度。

## 固定页面工作项引用升级

EasyORM以增量方式创建 `p_work_item` 及其索引，无配置项、外部调用或文件迁移。启用前确认表与描述同步成功，先发布后端再配套前端；旧客户端不受影响。停止旧写入和清理节点后升级，不能混跑不认识工作项关联的旧永久清理逻辑。

同窗口整库备份须包含 `p_work_item`、固定修订和 `p_creation_receipt`。新增表保存项目私有URL和备注，备份与数据库访问采用原项目私有资料要求；引用自身没有文件副本，不因链接而备份外部网站。离线存储引用导出同时核验项目/版本/修订关联，不输出URL和备注。

回退应用时保留增量表及其数据，不手工drop。完整回滚仍停写并恢复同窗口数据库和原型文件，先核对非空引用、固定归属、并发版本及请求重放，再开放流量；仅保留新表不代表旧应用能安全执行版本永久清理。该说明不等于已经完成非空工作项的备份恢复演练。

## 人工视口自测升级

停止旧写入及清理节点，同窗口备份数据库、固定修订文件和回执，再由EasyORM增补 `p_viewport_check` 18列、三组索引及中文描述；无新配置、外部调用、数据回填或文件迁移。先发布后端再配套前端，旧客户端接口不变；不能混跑不认识新关联表的旧永久清理节点。

在隔离副本确认非空人工记录、固定页范围、READ/EDIT交集、CAS与未知结果原键重放，并在整库恢复后核对完整记录和回执。运维SQL纳入新表覆盖、逐行摘要及项目/版本/修订/叶子页面归属，不输出人工正文。回退应用保留新表和数据，不手工drop；完整回滚应停写并恢复同窗口数据库和文件。仅保留表不能证明旧清理逻辑安全，此说明也不等于已完成实际恢复验收。

## 邮箱身份与SMTP

访问者身份默认关闭，由分享管理员逐条开启。邮箱OTP需要SMTP；无SMTP时原型预览仍可用，邮箱验证明确显示不可用。管理员可对单个分享额外允许“未验证”低保障身份，访客须主动选择且界面保留未验证标识，不因邮件故障自动切换或标为已验证。固定分享的邀请通过管理员手动复制链接交付；基础版邮件仅发必要验证码。可选业务模块经独立权益、规则及当前收件范围授权后使用同一 SMTP 客户端，不能借验证码入口传入业务主题或正文。

SMTP客户端配置集中声明在 `bootstrap/src/main/resources/application.yml`：`spring.mail.host` 默认为空，未配置时不启用发送，也不在启动时连接服务商。填写标准 `spring.mail.host/port/username/password`，默认SMTP端口587、认证及STARTTLS启用且要求升级TLS，服务端身份校验开启；按服务商要求覆盖真实属性并使用有效TLS信任链。SMTPS需明确设置protocol为smtps及端口465，使用同一properties中的mail.smtps配置。发件地址使用 `spring.mail.properties.mail.smtp.from`（便利变量 `SMTP_FROM`），非空配置优先，空值取非空username，仍为空才取本机身份prototype-hub@localhost；必须填写服务商许可的单一完整邮箱，例如 `sender@example.invalid`，不能只填产品名称，也不接受显示名称、地址列表或换行。显式错误值不会静默改用认证账号，而是在连接前拒绝发送；若认证账号就是许可发件邮箱，可将 `SMTP_FROM` 留空复用它。连接、读、写默认各五秒，可用同级 `mail.smtp.connectiontimeout/timeout/writetimeout` 覆盖；这些是socket超时，不是DNS解析或第三方调用的整体耗时上限。SMTP/SMTPS的 `mail.smtp.localhost/mail.smtps.localhost` 缺省为localhost，避免为EHLO反查本机DNS；服务商要求FQDN时应在 `spring.mail.properties` 中显式填写并保留有效DNS配置。SMTP debug必须关闭。不确定发送不自动重试，失败仍占限额，不能标为已验证。

默认单客户端没有主机、JNDI或原生Session主机配置时，邮件健康项返回 `UNKNOWN`（`configured=false`）且不连接SMTP；配置后的连接/认证失败仍返回 `DOWN`，自定义/多客户端和 `management.health.mail.enabled` 等标准健康配置保持有效，健康检查不发送邮件。

会话的 `spring.mail.properties.mail.from` 缺省复用上述发件地址，让MIME Message-ID直接取得发件域，避免生成邮件标识时反查本机DNS；显式填写的值会保留。该属性与SMTP的EHLO主机名职责不同，真实邮件服务仍需正确的服务端DNS、TLS及认证配置。

SMTP和SMTPS分别读取 `mail.smtp.from`、`mail.smtps.from` 作为envelope发件覆盖；没有协议专属覆盖时，客户端从邮件From头取得发件邮箱。直接配置这类原生属性时，应与许可发件身份保持一致，应用不会重写显式覆盖值。连接/认证成功只证明SMTP会话可用，不能证明MAIL FROM、收件人或DATA阶段会被服务商接受，也不能证明邮件已到达收件箱。

验证码发送失败对外仍返回503与 `PROTOTYPE_HUB_REVIEW_MAIL_UNAVAILABLE`，不返回邮件服务商原始异常。查看共用 `SmtpMailTransport` 的固定 `reason` 排障：`FROM_ADDRESS_INVALID` 检查最终发件邮箱；`AUTHENTICATION` 检查服务商SMTP开关及专用授权凭据；`TLS` 检查证书、信任链与协议端口；`DNS`、`CONNECTION`、`TIMEOUT` 检查网络和有限超时；`DELIVERY` 检查许可发件身份、收件策略与供应商额度；`CLIENT_CONFIGURATION` 检查本地邮件生成配置；`WORKER_REJECTED` 检查有界工作线程的生命周期或负载；`UNKNOWN` 结合安全异常类型继续定位。日志只包含类别、有界异常类型、协议与端口，不包含原始message/cause、邮箱、验证码或凭据。修改私密配置后重新加载资源并重启服务；保留TLS及服务端身份校验，不通过开启SMTP debug或自动重发来排障。

共用传输返回 `accepted/failed/unknown` 及固定原因，不保留异常 cause。`accepted` 只表示 SMTP 服务商受理，不证明到达收件箱或已读。只有明确发送前的 DNS、连接或工作池拒绝可返回 `knownPreSendRetryable=true`；超时、DATA 后断连、部分发送或无法确定阶段的异常均为 `unknown`，不能自动重发。固定原因另含 `NOT_CONFIGURED`、`BUSINESS_NOT_ALLOWED` 和 `INVALID_MESSAGE`。基础 OTP 将所有非受理结果保持为原有503，失败仍占限额。

SMTP专用工作池的 MBean 为 `org.jetlinks:type=NotificationSmtp,name=shared`，只读 `Active/Queued/Completed/Rejected` 计数，四个工作线程、全局64个等待任务。注册或注销失败不阻断主业务；MBean不暴露收件人、正文、验证码或重发操作。单次传输使用 `notification.smtp.send` Observation，仅记录固定purpose、outcome和reason。

HTTPS终止或开发代理改写Host时，显式设置 `prototype-hub.review.trusted-origin=https://your-platform.example`；本地Vite通常为 `http://localhost:5173`，以浏览器实际地址为准，localhost与127.0.0.1不同。该值只能是单一完整HTTP/HTTPS origin，不含路径、查询、片段或账号；设置后仅接受它，不同时放开后台地址。缺省严格比较请求URI，不为此新增任意Forwarded信任或凭据CORS。

例如浏览器访问 `http://127.0.0.1:5173/share/...`，开发代理又把Host改为后端地址时，在本地私密配置中填写 `PROTOTYPEHUB_REVIEW_TRUSTEDORIGIN: 'http://127.0.0.1:5173'`；不要填写代理目标或分享完整路径。生产必须替换为实际HTTPS平台源，通用CORS的allowed-origins不能代替此配置。

邮箱身份接口的403保留不同原因：`PROTOTYPE_HUB_REVIEW_ORIGIN_DENIED`表示来源未被信任，检查上述精确源；`PROTOTYPE_HUB_REVIEW_COOKIE_REQUIRED`表示路径Cookie没有回传，检查浏览器Cookie、HTTPS及代理路径；`PROTOTYPE_HUB_REVIEW_CSRF_INVALID`表示当前Cookie和CSRF不匹配，重新载入身份验证。`PROTOTYPE_HUB_REVIEW_DENIED`仍表示分享或身份策略授权失效，不应通过放宽Origin、Cookie或CSRF解决。错误响应不会回显这些凭据或请求头。

`prototype-hub.review.cookie-secure` 默认true，仅本机HTTP测试设false。生产使用HTTPS；Cookie固定Path要求保留现有 `/api` 公开前缀及代理剥离语义，不能改为根路径解决代理问题。Cookie只发往review子路径，runtime与iframe不携带访客身份。

原生环境变量为 `SPRING_MAIL_HOST/PORT/USERNAME/PASSWORD`、`PROTOTYPEHUB_REVIEW_TRUSTEDORIGIN`、`PROTOTYPEHUB_REVIEW_COOKIESECURE`，也可沿Compose现有格式填写 `- "prototype-hub.review.trusted-origin=https://your-platform.example"`。主配置同时声明SMTP/SMTPS的认证、STARTTLS/SSL、服务端身份校验、连接/读/写超时及EHLO身份，发件地址可用 `SMTP_FROM`；TLS等map参数建议使用私有YAML或精确命令行属性，不提交真实密码，完整可用项以application.yml为准。模板见 `application-local.yml.example`。只有隔离的loopback测试接收端显式关闭认证/TLS，不沿用到生产。

备份全部九张评审表 `p_review_guest/p_review_unverified_guest/p_review_challenge/p_review_session/p_review_rate/p_review_invitation/p_review_thread/p_review_message/p_review_event`、相关 `p_creation_receipt`、分享配置及密钥，恢复副本核验未过期身份、邀请完整绑定、页面/线程归属、公开与内部可见性、原到期时间和旧撤销状态；不要单独恢复会话、邀请、消息或重置限频与回执。独立进程工具使用整库 `pg_dump/pg_restore`，完整性比较清单不等于备份的选表范围；仅有四张历史评审表的比较结果，不能证明其余五表已通过恢复验收。

九表恢复验收须在备份前通过真实接口建立非空的邮箱与未验证身份、待用/已消费/已撤销邀请、公开线程与回复、内部备注、状态事件及幂等回执。停写后比较行数与内容摘要；恢复到新数据库和两套新文件根后，先在启动应用前精确比较快照，再核验原身份、期限、配置代次、撤销状态、本人范围、内部备注隔离和原请求键重放。不得为通过演练重置到期时间、限频或授权；启动后的清理只能采用已明确验证对象的预期差集，不能忽略整张短期表。

当前完整评审图还必须包含第十张 `p_review_association` 长期授权/撤销审计及完整创建/撤销回执。独立进程工具以同一组备份前非空数据验证工作项、线程非空几何锚点和内部负责人、活动与撤销人工授权，以及READY/EMPTY/LIMIT_EXCEEDED文案快照、静态原文和人工维护。恢复后沿当前动作权限与项目READ/EDIT执行读取、拒绝及原请求重放；原作者、固定修订/页面、出现处、独立并发版本和人工内容不可被重建或重写。来源未验证身份到期不删除授权审计；撤销记录不得因恢复或原创建键重放而重新生效。

恢复后新建的浏览器邀请与文字评审夹具用于验证实际服务可用，不代替备份前数据的持久性检查。自动化只用隔离本地SMTP和 `example.invalid` 夹具，不向真实客户发送测试邮件；报告仅保留有界行数、摘要和布尔结论，不输出邮箱、验证码、邀请原文、Cookie、正文或访问凭据。验收以本次完整进程报告为准，不由表清单或文档声明推定成功，也不代表外部SMTP、其他数据库/浏览器或目标生产部署已验。

邀请只适用于活动、已开启身份且修订有效的fixed分享；latest先由管理员明确选择固定修订。链接有效期为24小时与分享到期时间的较早者，服务端只保存凭据摘要，丢失后不能查询原始链接。创建受独立的项目60次/小时、收件邮箱5次/小时及60秒冷却限制，不退还或占用OTP发送额度。传递时按敏感链接处理，勿放进公开Issue、访问日志、截图或分析平台；公开外壳清除URL片段，凭据不进入原型iframe、本地存储或业务邮件。

访客须输入指定邮箱并完成新的OTP，即使已有邮箱身份也不能直接接受邀请；SMTP故障不会自动接受或改走未验证身份。邀请不是仅受邀者访问策略，普通分享入口保持原授权。分享配置/密钥变化、暂停、撤销、到期或回收均使旧待用邀请失效，邮箱访客停用再恢复也不能复活旧邀请。撤销邀请不能撤销已建立的会话，需要时停用该访客；已由SMTP受理的验证码无法收回，但失效邀请不能继续验证。没有人工身份关联或未验证身份恢复入口。

项目详情的访客管理沿分享查询/保存动作与项目SHARE权限，按email/unverified等级分别分页；已验证邮箱只显示脱敏值，低保障身份没有邮箱。停用即时阻断对应身份并撤销旧会话；邮箱身份还撤销验证码，重新启用要求新OTP。未验证身份即使重新启用也不能恢复旧Cookie或延长期限，丢失/退出/到期后不能按姓名、公司或邮箱自助找回，没有人工关联入口，需由管理员线下处理；新申请是另一身份，不自动合并为邮箱联系人。这些操作不改变匿名预览策略或退还限频额度。分享配置换代后须重新取得分享证明；仍带旧Cookie不妨碍明确申请另一随机身份，但不会恢复旧身份或旧访问凭据。

页面反馈默认关闭；管理员在有效fixed分享中开启身份及allowComment。历史空值按false，旧客户端省略或传null保留存储标志，身份关闭时有效反馈许可仍为false；新界面关闭身份同时关闭反馈。每次策略修改仍CAS并换代，不能靠恢复开关使旧会话重新授权。客户逐页接口仅能在同一分享和固定页面读取本人线程，不能靠另一分享或自填姓名找回；失效身份只允许明确重新验证，不自动重投文字。PM通过预览中的反馈入口手动查阅，查询和写入均要求项目EDIT及对应版本动作，项目查看者不能读取内部备注。

“全部页面反馈”仅汇总当前固定修订，原当前页反馈仍为默认入口。客户仍只能查看同一分享、本人guest及身份保障等级的线程；成员仍须项目EDIT和版本query，不新增角色、菜单或授权。总览只读且使用服务端真实分页，内部备注和分派不改变公开计数、排序或时间。成员可组合状态与“全部负责人／分派给我／未分派”筛选；分派给我只按服务端当前账号匹配，不能借分派取得项目访问权。未分派仅为负责人ID为空，不可用负责人仍保留原分派，须在原线程入口明确清除或改派；分派完成后返回总览手动刷新，不自动轮询或转交。未完成身份或待用邀请时不请求总览；完成原显式验证后可返回原筛选和页号。选择结果仍须校验当前manifest和完整三标识，再走原线程详情授权；打开总览不丢弃草稿或未知请求，跨目标放弃须明确确认。此入口不是平台全局工作队列，不新增配置、缓存、调度器或业务邮件用途。

成员责任筛选升级只由EasyORM增补p_review_thread的 `(revision_id,assignee_id,public_updated_at,id)` 复合索引，无新表、字段或配置；启用流量前确认同步完成并保留旧数据。先部署支持该筛选的后端，再配套发布前端；旧后端可能忽略新字段而返回未筛选结果，不能将这种响应视为“分派给我／未分派”已生效。未选择责任筛选的旧客户端及公开入口保持原行为，备份范围和存储清单不变；不以索引升级宣称已完成新的恢复演练。

线程链接只增加外壳URL的revisionId/pageId/threadId定位，不增加授权、表结构、配置或通知用途。成员仍须当前项目EDIT与版本query；客户仍须同一分享、固定页面和本人身份，密码、OTP及待用邀请流程均不能被链接跳过。链接无法恢复丢失的未验证身份，也不把PM链接自动转为客户链接。排查“线程不可用”时检查完整单值目标、当前分享与身份、许可及项目范围，不通过删掉错误参数自动回退首页；目标不在列表当前页或筛选中不代表线程不存在。复制链接不含访问凭据或邀请片段，普通页面链接仍可用；分享停用、撤销、到期、策略换代、身份到期及项目/版本回收后的旧链接继续拒绝，已失效数据不在界面保留。

反馈绑定选定页面，不跟随原型内部导航；访客初始投稿或已有线程的回复可手动附一张PNG/JPEG，正文仍必填，不增加成员创建客户线程的入口。外壳保留同目标草稿，身份过期后同一作者明确验证可保留文字、File和请求键再提交。网络结果未知时保留原请求键，先刷新核对并由用户决定重试，不换键自动重发；文字与附图创建不能用同键表达不同内容。内部备注不会修改公开线程时间、状态或排序。领域事件仅保留30天，现有周期每次最多删除50条；到期不删除线程、消息或身份历史，不建立业务发送任务，不新增SMTP用途、调度器或常驻队列。业务提醒未实现，不能把网页回复称为邮件已发送。

访客创建反馈时可明确采集根页面点、矩形或椭圆，保存为CSS整数像素位置和当时文档/视口尺寸；成员与访客仅在有权查看线程后手动定位。仅支持根文档，不穿透子frame；外壳按当前清单页面和encoded运行路径检查正常内部导航，路径变化或含query/hash时禁用采集/定位，原型不能据此指定另一页面。它是用户位置快照，不是对恶意原型的可信证明，也不持续跟踪元素。文档或视口尺寸任一不符时明确不可定位，不拉伸或自动迁移；同尺寸动态内容也可能与原位置不同。

几何与文字、可选图片及请求键一起保留在当前范围草稿中；同一作者验证往返或未知响应不自动重投，修改几何代表新意图。切换范围或实际作者后清理草稿和旧标记。原型只接收明确操作所需的几何与非授权通道信息，不接收反馈正文、身份、线程标识、图片或平台凭据。前后端及注入运行脚本应配套发布，保留原sandbox与no-referrer策略，不为定位加入allow-same-origin。

升级由EasyORM为p_review_thread增补可空anchor字段，以文本保存几何JSON，旧线程保持无锚点，不需新配置、依赖、调度器或SMTP用途。整库与整行内容摘要包含该列，存储清单格式不变；原备份保留固定修订/页面归属，不把原有空锚点恢复结果当作非空几何恢复已验。回退前仍须验证同窗口数据库与文件副本，不能让旧客户端重写或猜测已存锚点。

元素位置使用独立可空 `p_review_thread.element_target` JSON文本列，EasyORM仅增补该列；旧线程及旧根文档几何保持原值。必须先确认数据库同步和支持新元数据的后端就绪，再配套发布前端及注入脚本；旧后端可能忽略新字段，不能将其响应称为元素定位已保存。无新配置、外部请求、依赖、文件迁移、调度或常驻队列。几何与元素位置互斥，均不修改固定修订/page归属或现guest/成员权限。

子frame仅显式进入已注入的包内文档，上限四层；未注入/外部frame、导航、元素隐藏/缺失/重复、提示文字或末层视口变化均显示不可定位，不自动重锚。运行时在每层本地绘制和滚动，不猜测跨frame坐标；原sandbox和凭据隔离不变。排障应核对固定页、当前资源路径、frame握手及唯一元素，不使用放宽origin或allow-same-origin消除失败。

联合备份、重启和隔离恢复必须包含一条非空element_target及其原创建回执，核对完整元数据、固定页面、原键重放和完整行业务摘要；旧的仅非空anchor样本不证明元素元数据恢复。回退保留新增列与数据，不能让旧客户端覆盖位置；不得将客户端无法定位视为线程应迁到新修订或应删除。

线程负责人仅在成员预览中处理当前选定线程，使用版本query/save与当前项目EDIT，不增加菜单权限、角色、配置或通知用途。候选仅为当前启用的本项目owner/editor；有效管理员可沿既有管理例外操作，但没有项目绑定的管理员不是负责人候选。负责人不会授予资源访问权，公开分享和原型iframe不读取分派数据，公开时间、状态版本与消息计数不受影响。

停用账号、移除成员或降为viewer后，原负责人显示不可用，须显式清除或另选目标，不自动转交。同一账号重新启用或重新成为owner/editor可再次可用；删除账号则在原同步事务中清除所有分派并增加独立版本，失败回滚，不能通过重建相同ID找回分派。遇到409先刷新负责人并重新确认；未知结果保留原请求键手动重试，旧键重放返回当前投影而不恢复旧目标，不自动投稿或清空未发送的文字和图片。

升级由EasyORM增补p_review_thread的四个可空assignee/assignment字段；保留全表数据、账号和成员谱系、事件及回执，不手工清零并发版本。整库备份与整行摘要包含这些列，存储引用清单格式不变，无新表或文件路径；已有演练结果不代表非空负责人已经通过恢复验收。实际恢复时应在副本核对负责人、独立版本及当前账号/成员可用性，不从旧快照自动新增授权。此功能没有全局待办、主副负责人、自动分派或业务提醒。

私有消息图片保存在原型存储根的 `projects/{projectId}/review-images/{attempt}/image`，首消息与回复复用同一存储和清理方式，与不可变发布目录隔离，不使用品牌图公共静态地址。限制为一张实际PNG/JPEG、原始字节不超过5 MiB、宽高各不超过16384且总像素不超过16000000；不支持SVG、自动截图或通用文件。图片继承消息public/internal范围，只能通过当前授权的POST接口取回，响应private/no-store；客户端手动查看并使用外壳Blob URL，原型iframe不接收图片或凭据。原文件名不保存，但原始图片可能含EXIF等信息，上传者应先自行处理敏感内容；已传给合法客户端的字节不能召回。

备份必须包含p_review_message的六个image_*字段、相关回执和整个原型存储根，不能只复制revision/site或品牌图片目录。非空图片恢复检查应在停写后比较数据库元数据与全文件hash，恢复到新数据库和新存储根，启动前精确核对，再使旧根不可用并用同一JAR按原权限读取原公开/内部图片、确认公开身份不能读取内部图。恢复后新上传的图不证明备份前图片已恢复；实际通过与否以绑定JAR和工具摘要的本次报告为准，不由文档推定。

明确回滚/未提交的上传候选会补偿或登记既有文件清理队列，UNKNOWN不得删除潜在已提交图片。突然断电/退出可遗留未引用候选，停写副本使用匹配实际结构的完整引用导出及离线审计处理；旧v2只供检查，不可执行完整修复。软删图片随固定30天保留，永久清理先登记review-image任务再删消息，提交后的worker重查包括内部和软删消息在内的所有引用；失败按既有策略退避，不能手动清空队列或猜路径删图。操作说明见[数据库与存储核验](DATA.md)。

升级时EasyORM只新增缺失的评审表、分享许可与会话/challenge字段，原邮箱表的必填约束不变，旧challenge的空invitation_id保持普通OTP语义。停止全部旧后端节点并配套发布前后端；不要混跑忽略反馈隔离、邀请绑定、身份等级、许可或停用状态的版本。备份/恢复须同时保留全部p_review_*、相关创建回执、enabled/config_version、verification_level、原expires_at与分享策略；不得只换回旧JAR作为安全回滚。八小时未验证身份及会话、限频窗口和到期邀请由既有周期逐表最多50行清理，不需要新增调度器或人工删表；恢复后仍按原期限失效，不能重置时间找回旧身份或邀请。版本/项目及相关修订永久清理同事务移除对应反馈、事件、邀请和回执，软删保持原分享撤销与30天文件回收规则。

当前通知传输仍位于原型模块，仅提供身份验证用途。邮件与短信传输后续会抽离为独立通知模块，复用同一NotificationGateway与配置；短信、通知管理界面和业务投递尚未实现。基础OTP保持独立可用，业务通知仍需各自的权限与用途检查，不把任意业务内容伪装验证码。

日志只收集白名单元数据并在落盘前脱敏；网关/CDN/错误日志同样不能记录完整分享URL、认证头或密码，也不得记录邮箱请求体、完整邮箱、验证码、Cookie或CSRF。安全事件按 [SECURITY](../../SECURITY.md) 私密报告。

见 [配置](CONFIGURATION.md)、[数据库](DATA.md)、[日志](LOGGING.md) 和 [发布指南](RELEASE.md)。

原型存储以实际 `prototype-hub.storage.root` 为准。Linux 路径区分大小写，默认配置的 `protoHub` 与本地/Compose 示例的 `protohub` 并非同一目录；已有部署保持原目录和配置，不将示例路径视为迁移指令。

## 统计概览升级与回滚

停止旧写入/清理节点并联合备份数据库与文件，在独立恢复副本核对后再升级。EasyORM只增补访问事件表、两个安装行字段及索引；启动填充此前为NULL的采集起点和私有随机签名密钥，不改已有业务数据或部署身份。先后端再前端，旧前端忽略新响应字段；旧客户端不确认访问造成缺数属于已知限制。反代Origin沿现有访客身份配置，不新增转发头信任、外部遥测或通知渠道。新统计菜单仅在内置产品父菜单有效且不存在相同ID/编码/路由时增补，保留手工菜单、禁用入口、角色授权及用户首页选择。

整库`pg_dump`须包含`p_share_visit`及`p_installation`完整行；保存并对比`tools/snapshot-db.sql`的`installation/share_visits`摘要。恢复时在停写副本核对采集起点、签名密钥、访问事件、实际修订和聚合结果，再打开流量；不打印或提交原始密钥/备份。签名密钥丢失会使未过期票据失效，不应为了找回票据重置统计起点或清空历史。35自然日保留由既有维护周期每次最多删除500条到期事件，故障或积压可延迟物理删除，统计不会返回窗口外事件；永久版本或项目清理同事务删除对应访问记录；当前访问量是尽力记录，资源浏览与统计确认独立，采集失败不会阻止浏览但可能缺数。

隔离恢复工具通过真实访问确认建立事件，重启及恢复后重放仍有效的同一票据，核对原行内容与统计结果。只在自身停写的临时数据库中显式定龄代表事件、短身份及事件审计，登记清理前的具体行身份；恢复后只允许该精确到期差集，不能忽略整张访问表或评审表。页面实际浏览可能产生新的合法访问，界面对比应在恢复后新浏览前记录统计，再单独核对新增事件，不把新访问与重复计数混为一谈。

本次升级为加法变更。仅回退统计功能时，先停止新增采集并回退配套前后端代码，保留新增表、安装起点、签名密钥和已采记录；不需要为关闭统计界面恢复整库，不删除新表或重置安装行。回退前在副本验证目标旧JAR能读取原有业务并保留新增数据。整库恢复用于灾难恢复或已确定的数据损坏，需要数据库与文件使用同一时间点并对账，且会影响备份后的业务写入，不能与普通代码回退混为一谈。跨副本依赖同一数据库唯一键及项目→版本锁，不依赖进程缓存；没有高级商业模块也可独立构建和运行此基础能力。


## Local credential trust and recovery

Configure `prototype-hub.license.trusted-public-keys` as a map from issuer key ID to Ed25519 X509 SubjectPublicKeyInfo DER encoded with standard Base64. The default is empty; no production issuer key is bundled. Invalid key encodings and private/RSA keys fail startup. Obtain public keys through your trusted issuer channel and keep the signing private key outside the application, deployment configuration, source repository and backups exported for support. Never trust a key supplied inside an uploaded credential.

Administrators use **License & installation** to download the persistent installation request, import the resulting complete credential and inspect the verified declaration separately from actual admission. Capacity and advanced functions are independently authorized. No network activation or payment occurs. A successful v3 trial import starts its one-time 30-day clock even if Pro is absent; inspect the confirmation before importing. The installed optional Pro policy determines actual feature admission, while community-only installations report the module unavailable. Replacing the trust configuration takes effect on application restart; reads then revalidate the persisted credential. Retain an old public key during an intended rotation until a newer credential is accepted, or expect the old record to show untrusted. A failed import preserves the previous accepted record.

Include the full `p_installation` row in quiescent database backup/restore. Compare the installation digest, ID, accepted sequence and fingerprint before reopening writes. Keep the issuer's latest credential/sequence for recovery reconciliation: local-only code cannot guarantee anti-rollback after restoring an older database. Do not publish raw database rows, credential documents, signatures or support logs containing submitted documents. Code rollback leaves additive fields and existing files in place. Admission depends on the running binary and installed extensions; verify its defaults before reopening writes. Authentication-only OTP and existing basic resource operations remain independent.

### Capacity extension compatibility

Community builds run independently without capacity extensions and admit five projects with five logical versions per project. Compatible optional extensions consume only verified declarations through the public pure policy contract; invalid output fails instead of granting unbounded capacity. Remove an extension only after recording resource usage and accepted credential sequence/fingerprint. Existing resources are retained when usage exceeds the resulting limit; new creation consumes capacity; restoring an already counted project does not consume a second slot, existing logical-version revision updates do not. No new schema migration is required for this extension contract. Reverting to older binaries also reverts their admission semantics, so review and constrain that version's settings before reopening writes.


## Original image/SVG exports

Internal exports reuse the existing upload/extraction limits: at most 20,000 selected files and no more than `maxZipFiles`; selected uncompressed bytes up to `maxExtractedSizeMb` (default 2 GiB), file/ZIP output up to `maxUploadSizeMb` (default 500 MiB), and reconciliation JSON up to the existing 32 MiB manifest cap. Four request-scoped exports may prepare or transmit concurrently; a fifth returns 429 without a persistent queue or new configuration. ZIP overhead and its embedded reconciliation JSON count toward the output cap. The full immutable manifest remains bounded by the existing upload contract; asset paging does not change database pagination.

Preparation uses the existing bounded `FileWork` scheduler and an exclusive OS temporary directory named `prototypehub-assets-*`; archives are streamed to disk, then streamed to the response in 64 KiB buffers. Allow temporary disk space for up to four maximum outputs, plus normal upload storage, and configure the process temporary directory on a suitably private volume. Each selected source is checked against current account/action/project/version authorization before its size/hash copy, and the completed output is reauthorized before sending. This can require one authorization round trip per file; maximum-size throughput has not been established by the API contract. No database transaction spans compression or transmission.

Normal completion, preparation errors and client cancellation close the request's streams and delete only its exclusive directory. Cancellation marks the attempt before queued cleanup, preventing a late queued file operation from recreating the directory. A hard process/OS crash cannot run reactive cleanup; after confirming the owning process is stopped, operators may remove its stale `prototypehub-assets-*` directories from the configured OS temporary location. There is no background export or automatic crash-recovery claim. Do not delete active directories or prototype source storage. Already delivered bytes cannot be revoked. Existing storage backup/restore and source permissions remain required; missing/corrupt files yield a failure before a complete attachment is sent.

## 历史评审授权升级与回退

升级前停止旧写入节点，联合备份数据库和原型文件，在隔离副本验证恢复。启动由EasyORM增补 `p_review_association` 和索引，保留原身份、线程、作者及消息；确认旧数据、可空唯一授权槽和重启后的活动/撤销记录正常，再配套发布前端。避免混跑忽略新增授权状态的后端节点。

人工核实依据由有权操作人填写，服务端不验证其线下事实，也不发送邮件或业务通知。授权不代替邮箱身份验证；实际访问仍依赖有效评审会话、当前分享和固定修订。分享策略/密钥变化、访客停用再启用后应刷新状态，显式撤销旧记录再重新核实，不能手改代次、槽或审计以恢复授权。撤销影响未来请求，已交付图片不能召回。

仅回退此功能时停止新写入并回退配套前后端，保留新表和审计，不执行删表或逆向改写原作者。旧后端忽略关联并恢复原本人访问边界；已经保存的邮箱访客回复仍以该访客署名。回退前在副本验证旧JAR兼容；灾难恢复另按同窗口数据库/文件备份流程执行。项目/版本永久清理会删除其关联及操作回执，普通身份/事件到期清理不会删除该审计。

## 固定页文案清单升级与恢复

停止旧写入节点，联合备份数据库、不可变原型存储及回执，启动现有EasyORM同步增补 `p_copy_snapshot`、`p_copy_entry` 与索引，无全库文案回填或文件改写。先在隔离副本验证旧项目可读、首次提取/EMPTY/预算失败持久化、人工维护、CAS/请求重放、真实数据库分页及全量CSV/JSON，再配套发布前端。文案仅对内部READ/EDIT成员开放，不新增guest或外部需求访问。

预算失败为明确LIMIT_EXCEEDED，GET查看limitReason；不会保存截断的静态集合，仍可手工补充动态文案。原文件缺失或摘要不符为409，应核对同窗口备份，不手改摘要、不把损坏当空页、不刷新已有快照以覆盖人工。源HTML不超过2MiB，静态去重2000条、完整出现10000个及总文字UTF16长度2Mi；人工200条。导出最多64MiB，四个请求级槽；失败不返回部分附件，无后台导出任务、临时存储或新运维MBean。沿既有HTTP/SQL追踪及FileWork排查，不记录文案正文、需求URL、请求键或凭据。

未知写入结果保留原scope/输入/请求键重放，先恢复当前账号/动作/项目权限；勿用新键重复提交。回滚前停止新文案写入并回退配套前后端，保留两表和人工维护数据，旧应用可忽略新增表；先在副本验证旧JAR与旧功能。软删期间数据仍保留，授权永久清理版本/项目才删除对应文案及回执。此功能不请求需求URL、不执行原型JS、不承诺运行时可见文字或自动翻译。

## 固定修订私有资料升级与恢复

停写并取得同窗口数据库、原型存储及系统文件备份，先在隔离恢复副本启动EasyORM增补 `p_revision_material` 和表/字段描述。资料表保存人工来源、文件摘要及五个可空text派生列，不改旧manifest、原ZIP或来源历史。新上传资料仅内部READ/EDIT开放，不发送外部通知、访问来源URL或渲染Office。

备份包含完整资料表、创建回执和 `projects/*/materials/*/content`，同时保留原型来源所引用的original.zip。使用含资料引用的完整清单及配套 audit-storage验证固定项目/版本/修订关联、原字节数及SHA-256；缺引用或损坏时禁止离线清理。旧format3不能证明新资料目录无引用。回收站恢复应保持同一资料ID/修订/摘要并重验授权；30天永久清理先事务登记material任务，再由现有持久队列删除无引用目录。回退必须保留新增表和文件，旧工具不能处理新目录。

独立链接无需DDL或文件目录，只保存资料表和原创建回执；数据库五个文件字段的空串/0哨兵表示无载荷，不能据此创建或清理文件。恢复保留原链接ID、固定修订、标题及目标，并重验当前权限；移除关联不会改变外部内容。每修订100条链接独立于原图片/文档预算。备份使用更新后的export-storage-manifest.sql校验链接父归属、哨兵及必填字段，文件清单仅包含真实文件，使用配套 audit-storage.py 核验；不把URL/备注放入文件清单。旧export遇链接将报完整性错误，不能据其结果执行清理。

回退前停写并保留联合数据库/文件备份；旧应用不理解link，不得混用其资料CRUD、项目/版本永久清理或旧export清理。无结构回滚或自动删链迁移；旧三种资料和原件字节保持，升级也不会后台访问或认证链接目标。

PDF视觉使用已有PDFBox按请求绘单页PNG，输入仅为已校验原件的私有临时副本；不嵌入原PDF、不执行脚本/表单/链接、不访问外部资源。预算为20MiB/100页、96dpi、4096每边/400万像素/16MiB PNG，两个请求槽；隔离子JVM沿128MiB堆/64MiB元空间/单CPU/启动后30秒及2秒强杀回收。FileWork排队不计入子进程等待预算。取消会清理临时输入、输出及worker后释放槽；没有后台预绘、持久PNG、备份引用或正文状态更新。失败仍保护原件；只有原件存在且当前授权有效时才可下载，不把下载或文字层当视觉成功。系统字体和安装环境可能影响绘字表现，本机样本通过不代表全部客户PDF或其他系统。

正文增量只加可空列，不自动回填历史文档。新上传自动准备；旧资料由有query/save与EDIT权限的成员在固定资料页面显式准备/重试。NOT_EXTRACTED表示尚未准备，EMPTY表示没有文本层或正文，ENCRYPTED表示加密PDF，LIMIT_EXCEEDED表示超过输入/文字/XML/PDF页数或子进程等待预算，FAILED表示解析失败。PDF子JVM限制128MiB堆、64MiB元空间及单处理器，启动后最多等待30秒，超时强制终止并最多等待2秒回收；这不是包含FileWork排队和启动前工作的HTTP总耗时保证。上述状态不删除原文件，不能据此重置摘要、覆盖修订或宣称OCR完成。派生文本与原始文件一起按项目权限和保留期保护，日志/诊断不输出正文、搜索词或凭据。解析走已有FileWork有限线程，不新增后台全库任务；回退旧应用保留text列和原文件，旧应用忽略新增列。


### Historical test-only switch from schema1 to uniform P/V credentials

This is a breaking change from the old project-specific test model, not a seamless rights migration. Back up the complete issuer ledger and stop its processes. Preserve its original directory and explicitly select a new empty directory for the v2 issuer; do not delete `ledger.json` or `initialized` to bypass an unsupported or damaged ledger. That historical switch introduced version2. Current signing uses request/payload version3, preserves valid version2 ledger orders exactly and upgrades the ledger container to3 on the first new3 issue; the installation request remains version1. Never apply the old new-empty-ledger procedure to an existing valid version2 history. Use a new isolated test installation/database, obtain its request, approve P/V and issue a new order.

An existing installation with an accepted old test certificate retains its installation ID and accepted lineage/sequence/fingerprint and shows `unsupported`. A new empty issuer ledger must not be assumed to overwrite that record. Reusing that test installation requires an administrator to stop all application processes, take a complete database/file backup, explicitly reset the test-only license acceptance record, and verify the installation identity and unchanged project/file data before restarting; alternatively use a new test installation. This release performs none of these destructive actions and adds no reset, chosen-lineage or initial-sequence API. Do not apply this test reset procedure to production entitlements. Rollback uses matching binaries and same-window backups; it is not accomplished by deleting license records or reverting a JAR alone.

### Relative advanced trial upgrade

Stop old writers, back up the full database and prototype files, and upgrade to matching front/back ends before importing a v3 trial. EasyORM adds only nullable `p_installation.first_trial_accepted_at`, preserving old accepted credentials. Existing v2 permanent capacity and explicit permanent feature declarations remain usable with compatible Pro; v2 absolute trial declarations require issuer reissue3 and do not activate advanced features. Schema1 remains unsupported. The issuer preserves exact old order export/replay and never newly signs version2.

Confirm first import deliberately: the trial is 30 consecutive 24-hour days from the first successful import, not from issuance or module installation. Reimport, newer sequence and restart cannot restart it. Compare the returned receipt after an unknown result instead of issuing a new order. Do not edit the receipt, delete installation records or roll back the clock to regain time. If rolling back code, retain the additive column and backups, and stop advanced work that the old program cannot correctly gate. Offline database/clock cloning cannot be absolutely prevented.

### Project quota and durable recycle cleanup

Before upgrading, stop all old writers and retention nodes and back up the same-window database and prototype files. All retained projects now occupy the project quota, including the recycle bin and expired roots awaiting durable cleanup. Existing installations can therefore become at/over their project limit; keep those resources, allow current valid restores without an extra project slot, and block only new creations under the current admission result. Do not manually delete project roots or `p_file_cleanup` tasks to release slots. The automatic retention/cleanup passes release a project slot only after its dependent data and durable file cleanup finish; failed cleanup keeps occupation and retries after restart. Previously deleted roots cannot be recreated or recounted automatically. Logical-version recycle accounting is unchanged.

Verify active/recycled/pending project totals, at-limit restore, rejected new creation, cleanup failure and retry, and the final file deletion before assuming a slot is free. Rollback to an old binary changes the accounting and cleanup semantics; quiesce all nodes and verify a matching database/file backup rather than mixing old/new retention nodes.


## Basic search operation and rollback

Deploy matching frontend/backend code to expose the new read-only search endpoint. Startup supplements a missing built-in Search menu only under the enabled existing product parent; it does not overwrite a customized/disabled entry or assign ordinary-role grants. Administrators may expose that menu to appropriate users through existing menu administration. The endpoint requires current `prototype-hub-version:query` and project scope regardless of menu visibility.

Search uses the original tables and their existing indexes, including persisted material document text, with a maximum page size of 50. Literal substring conditions do not become index-backed full-text search merely because relationship indexes exist. Assess query latency and database plans against installation size, text volume and depth; this release does not claim arbitrary-scale full-text throughput or add Elasticsearch. Each request executes only its selected source type, with a database count and bounded page; no per-result file read, text extraction or authorization query is performed. Existing HTTP/SQL tracing applies; do not enable request-body or literal-parameter logging for sensitive search terms.

Rollback the paired code while retaining original source data, additive material text columns and menu entry; disable the menu if the older frontend lacks its component. There is no index rebuild, destructive rollback or change to project capacity, guest identity, drafts or notification delivery. Older nodes ignore the new text columns; mixed-version nodes must not be used to infer complete document search coverage.

## 版本替换回执升级

该能力复用既有回执表与不可变修订，不新增配置或存储路径。先发布支持带键替换和结果查询的后端，再启用对应调用方；旧无键客户端保持原行为。不要混用不识别带键语义的旧上传写节点，成功回执须与修订同事务保存。回退前停写并联合备份完整数据库与原型文件，保留回执与固定修订关系；旧节点不会提供新请求的去重保证。

这些恢复工具验证社区版业务图。可选模块若新增自身持久表，还必须执行该模块的备份、失效及恢复验收步骤；社区版通过不表示可选模块的数据或授权恢复已经验证。

## 固定页人工交付状态升级与回退

停止旧写入/清理节点并联合备份数据库与私有文件，在隔离恢复副本核对后再升级。EasyORM纯新增 `p_page_delivery`、描述及三个索引；确认已有项目、版本、修订、回执及文件摘要保持，旧页面明确未设置，首次保存后重启仍能读取状态和负责人。配套前端提供固定页详情、已设置列表、候选、CAS冲突与未知结果恢复；新修订不继承旧结论。被指派查看者仍只读；停用/撤员后保留姓名快照并显示不可用，新保存必须清除或重选。

回执按版本/修订保留，软删恢复不清空状态或请求键。未知结果以原完整输入和原键重放，不能把GET当前状态当作提交证明。30天永久清理沿原事务删除交付行及版本回执；数据库失败回滚后由原调度重试，文件删除仍走持久队列。不要混跑不认识新增表的旧清理节点，避免旧节点删除父版本却遗留状态。

仅回退此功能时先停写、回退配套前后端并保留新增表与数据，在副本验证目标旧JAR的原功能；旧清理节点必须暂停，或在受控窗口处理其未识别的新表清理职责。普通代码回退不删表、不重置config_version或回执。灾难恢复仍需同窗口数据库/文件联合恢复并对账，不能仅恢复新增表。人工状态不代表正式批准或自动验收，不触发业务通知。

恢复演练需实际保留一条非空人工状态、合法负责人和私有理由，重启及恢复后核对GET、原键PUT重放、列表与完整行摘要；空表或仅结构启动不代表此能力通过恢复。完整业务表对账应包含 `p_page_delivery`，数据库快照核对其 `page_deliveries` 数量/整行摘要；当前存储导出 `formatVersion:5` 的可选 `pageDeliveryReferencesChecked:true` 只证明固定页引用核验，不证明历史负责人资格或业务结论正确。缺该标记时不能把旧报告当作新增表已核验的证据。业务理由仅在隔离私有库验证，报告保留数量、摘要和结果，避免导出正文。

## Local runtime diagnostics

Open **Local diagnostics** under Prototype Management with an active administrator account and `prototype-hub-diagnostics:query`. A fresh database's default ADMIN grant includes the new action. An upgrade only adds the missing built-in menu to the existing enabled product tree: customized or disabled menus and existing role grants are preserved. The configured built-in recovery administrator retains the existing policy of receiving all enabled actions. For other administrators, grant the new query action explicitly through normal role authorization when upgrading; do not broaden unrelated permissions or enable a customized menu automatically. No new table or migration is required.

Refresh collects five bounded, read-only local observations. A partial result keeps successful sections available; retry a failed probe after checking local service logs, without sending raw logs or configuration to support. `complete` describes collection completeness only. Soft-deleted projects occupy capacity until durable cleanup succeeds. File space/writability is for the nearest existing ancestor and does not prove write access to a future child, integrity or backup recoverability. Cleanup counts may change concurrently; `unknown` is retained for manual classification, never a command to delete files. This page never invokes cleanup or SMTP connection tests. SMTP queue counters belong to this application instance, are approximate concurrent observations, and reset with its process; configured does not mean delivered.

Download exports the same displayed allowlisted JSON. It omits credentials, installation/customer/user IDs, filenames, paths, hosts, recipients, license documents and exception text. Review the preview before sharing even an aggregate snapshot. There is no upload or telemetry endpoint. The browser clears displayed diagnostics after authorization loss; a locally downloaded file cannot be remotely recalled. For connectivity, integrity, restore drills or release approval, follow their separate procedures rather than treating a green diagnostics page as evidence. Rolling back the matching frontend/backend only removes this view and API; existing business data and queue state remain unchanged.


## 区域人工功能说明升级与恢复

停止旧写入及永久清理节点，联合备份数据库和私有文件后在隔离副本验证。EasyORM纯新增 `p_element_description` 与两个索引；确认描述同步成功，再配套升级前端。不能混跑不认识新增说明表的旧永久清理逻辑。无新增配置、通知、外发、后台队列或文件迁移；旧版本回滚保留新增表，不做破坏性删表。

恢复演练必须包含至少一条非空说明、完整六字段、可选几何、CAS版本和原请求回执，重启及隔离恢复后核对固定页查询、原键重放与完整行摘要。备份按项目私有资料保护，不在验收输出打印正文。`snapshot-db.sql` / `preflight-db.sql` 纳入表和索引；存储导出通过 `elementDescriptionReferencesChecked:true` 证明固定页引用已核验，缺该标记的旧报告不能冒充新增能力恢复证据。永久清理后核对说明和回执均已删除，而未到期版本保持完整。

## 会话交付说明书

交付说明书复用固定修订清单、区域人工说明、修订资料及人工视口自测，不增加表、迁移、文件保留规则或备份对象。编辑只在当前页面会话中，关闭/离开前应下载所需结果；没有服务端草稿或导出历史可恢复。生成和导出均只读，要求当前菜单query及项目READ，不要求EDIT。

来源变更409时应先保留当前手工正文，再显式重新组装选定来源；不要将旧指纹改为任意值或默默覆盖草稿。正文提取元数据也参与来源校验，即使资料维护版本未变，重新提取仍可能令旧草稿失效。超过50页、200次资料/说明/人工记录引用、10次图片引用、1MiB普通文本或15MiB原始图片时应拆小文档，不能靠截断或取消来源核对继续。

Markdown附件是ZIP（`说明书.md`与`images/`必须一同保留），HTML附件是带严格CSP的离线单文件。图片只使用当前获授权修订中真实上传的PNG/JPEG，原始文件沿既有大小、路径与SHA256校验读取；不访问来源URL，不调用正文提取或浏览器截图。导出文件由下载者自行保管，后续项目权限撤销不会追溯删除已经下载到本地的文件。

## 正式批准与发布的升级和恢复

升级前停止旧写入/清理节点，联合备份整库与对应私有存储，并在隔离副本核对。新版本仅通过EasyORM新增 `p_revision_approval` 及三个索引，无旧行回填；已存在的修订首次读取应明确未批准/未发布，不能把历史浏览、批注解决或人工页面状态当批准。此能力不需要通知配置、外部凭据或额外存储包，也不会部署任何原型。

恢复核验须包含非空批准、发布、撤下或撤销历史及私有备注，重启/恢复后核对当前状态、分页历史、原键重放和固定修订摘要。回放旧发布键必须返回当前撤下/撤销状态，且历史行数不增加；同时检查访客只见5个脱敏状态字段。完整业务表集合纳入 `p_revision_approval`，使用 `tools/snapshot-db.sql` 比较其 `revision_approvals`/整行摘要，使用 `tools/preflight-db.sql` 及存储导出可选 `approvalReferencesChecked:true` 检查范围与指针。空表或仅建表启动不能证明正式决策通过恢复，原始姓名、备注及备份只留在受控本地环境。

沿原30天回收站保留期：软删立即使正式状态不可访问，恢复还原同一记录；永久清理版本/项目同事务删除正式历史与范围回执，不因“已发布”跳过清理。平台内发布标记不是独立永久归档、部署或公开授权；需要长期保留时应按安装现有备份/保留流程处理。回滚保留新增表，并继续停用不识别新表的旧清理/恢复节点，避免部分数据图丢失；不得单独恢复当前标记而漏掉历史或幂等回执。

## 演示脚本升级与恢复

升级前停止旧写入及永久清理节点，同窗口联合备份数据库与私有修订文件，在隔离副本验证后再使用新后端和配套前端。EasyORM只增补 `p_demo_script` 13列、四个索引与中文描述，无旧行回填、文件复制、新配置、外部调用或常驻队列。不能混跑不认识新表的旧清理节点或使用遗漏新表的旧恢复工具；回滚保留新表，不执行破坏性删表。

恢复验收必须包含非空脚本、不同步骤ID重复访问同页、步骤重排及讲解、开放后关闭的当前脚本和原请求键。正常重启及整库dump/restore后通过HTTP核对原范围、精确步骤次序和规范化正文，原创建/更新键应返回当前关闭状态，不能重复插入或恢复旧开放配置。仅启动建表或空表不能证明业务恢复。使用现有snapshot/preflight/export工具核对新表完整行摘要与 `demoScriptReferencesChecked:true`，确认原F06/F30数据未改；备份、原始正文及运行凭据留在受控环境。

软删除/恢复仍遵循现有30天策略，永久版本/项目清理必须把脚本及版本回执纳入同一事务；用失败阻挡fixture验证清理回滚，再验证成功清理。对固定和已解析精确修订的latest分享分别检查密码授权、到期、撤销、关闭shareEnabled后的后续拒绝；这些读取不新增guest/session/visit。演示无需批准或发布，也不会部署原型。

## Project organization upgrades and recovery

Stop old writers and cleanup nodes before the paired upgrade. Back up the whole database and existing files together; verify nullable project group/archive/version columns, `p_project_tag`, `p_project_favorite`, their uniqueness/indexes and current SQL inventory. Existing rows require no organization backfill. No new files, settings, route/menu grants or dependency are required.

A restored archived project still supports its ordinary reads/edits/shares and occupies quota. Soft-delete/recover must retain group/tags/archive and each account's private favorite/version. Check two different users and ADMIN separately after recovery. Original mutation keys must return current state; an old favorite=true retry must not reverse a later false. Do not reset counters or receipts to resolve409; refresh current state and explicitly decide whether to submit a new edit.

Rollback keeps the new columns/tables and all rows. Do not run old permanent-cleanup or export tools that omit the organization relations. Check `organizationReferencesChecked` in the storage manifest. Exports must not print group/tag/cover text or preference bodies. Validate restart and whole-database restore with a nonempty organization fixture before treating a deployment as verified.

## 页面追踪元数据备份与诊断

关系、人工入口、来源ID/版本及人工决策不产生文件，不改变清单版本。三表完整存在时`pageTraceabilityReferencesChecked=true`；历史完全无三表时false；部分存在时`referencesComplete=false`且完整性错误非零，即使空表也不能授权修复。缺列/坏JSON等SQL错误同样失败关闭。覆盖字段不证明实际备份恢复完成。

`preflight-db.sql`核固定project/version/revision/page、内容父页、CAS/时间、引用形状/安全整数/重复/上限；来源更新或删除的指针是合法历史状态，不强制来源行存在。`snapshot-db.sql`摘要三表完整行及source_refs顺序，不打印人工内容/历史作者。运行验证器同步当前BUSINESS_TABLES。停写同窗口保存整库、两文件根及外置配置，恢复前后核全部行/文件，再以授权API核入口、current/changed/missing、决策及原请求键。永久清理包含三表及原版本回执；软删保留，不以分页当前100条边冒称全包图。

## DTCG 规范包升级、备份与恢复

停旧写入及永久清理节点，同窗口保存整库、两个私有文件根与外置配置，在隔离副本验证新增`p_design_token_package`及索引、既有行/文件保持。无需新配置/外部连接；前端入口固定预览“页面资料→设计令牌包”。校验不等于第三方工具兼容认证，外部引用需作者先打包为同文档内容。

保留期内软删保留文件，恢复核同ID/来源/报告/hash和下载原字节。`token-package`持久任务只在包表无引用时删独立随机目录；到期清理沿现父图与用量释放机制。回退保留新增表/文件/回执，禁止旧清理器遗漏新图。

从 v5 起清单包含tokenPackageReferencesChecked:true及tokenPackageEntries。`audit-storage.py --delete-unreferenced`仍需离线与精确根确认；存在规范包目录时，旧format3/4或未检查报告拒绝修复。坏引用、缺文件、hash不符或符号链接在任何删除前失败。恢复先核完整原始行/文件，再以真实权限API核报告、上下文选择、来源CAS、原键current/missing及原字节下载；空表或单元测试不代表恢复演练完成。

## 组件代码卡升级、备份与恢复

升级前停止旧写入/永久清理节点，联合备份整库、现有两文件根和外置配置；在隔离副本验证新增 `p_component_code_mapping` 的17列及分页/清理两个索引，既有F27、回执与文件应保持。没有新配置、外部连接、文件抓取或独立后台任务。配套前端在固定预览“页面资料→代码映射卡”提供维护与安全文本卡包。

恢复核验必须包含非空代码片段/路径/框架、说明current/changed/missing及独立卡CAS、导入原键和后来删除的卡。重启/整库dump-restore后授权API精确读取原页；旧导入key仍只返回该批current/missing且不复活已删卡，原更新/删除key不改写后来状态。导出仅用户选卡的七文本，检查换行缩进和无内部ID；路径/片段可能含私有内容，卡包是用户主动导出的资料，不是脱敏报告。

用最新snapshot/preflight/export工具比对完整行摘要及`codeMappingReferencesChecked:true`；诊断只报数量/摘要/错误计数，不输出代码、仓库路径或链接正文。坏范围、坏指针形状须失败关闭，来源后来变更/删除本身合法。仅建空表或启动成功不算业务恢复验收。

软删保留与永久清理保持原30天策略；永久版本和孤项目清理需在原事务同时移除卡与版本回执，先用受控失败验证整图回滚再验证清理成功。回滚保留卡表和回执，不运行遗漏这些行的旧清理/恢复工具；需要数据回退时使用同一停写窗口的完整数据库与文件备份。该操作不部署原型、不发送外部通知。

## 基本可用性研究升级与恢复

停止旧写入及永久清理节点，同窗口备份整库、两个私有文件根与外置配置，在隔离副本核对新增`p_usability_study`和`p_usability_response`、索引及既有完整行/文件。无新配置、存储文件、外部研究平台、自动邀请或通知。成员从固定预览“页面资料”维护，受试者沿现有分享策略和访客身份参加，并在研究内单独明确同意。

开放后定义不可修改，关闭后不重开；开放前先检查将公开的任务、题目和同意文字。关闭停止新同意/保存/提交，但有效本人身份仍可撤回。成员结果包含受试者自由反馈，应沿原项目READ保护；匿名CSV只导结构化汇总，不导自由文本、身份、逐人编号或时间。导出后的文件由下载者管理，不代表唯一人数或自动行为测量。

恢复验证应包含非空submitted和清空答案的withdrawn行、普通文本/选择/评分、关闭后的本人撤回、CAS及原同意/保存/提交键current/missing。停写时逐行核完整两表及版本回执，再启动验证成员/本人隔离和完整汇总；不能只比空表数量或启动成功。保留F22原过期时间，既有unverified guest到期可消失，历史答卷不因此丢失或延长身份。当前会话、分享变更/撤销及CSRF仍每次检查。

使用当前snapshot/preflight/export与audit工具及从 v6 起提供的`usabilityReferencesChecked:true`核研究范围、固定真实页面、定义/答案/状态和引用形状；部分研究表或未检查报告会阻断文件修复。报告仅计数与摘要，原始答卷、身份、凭据和备份留在受控环境。软删/恢复保持研究和答卷，永久版本/项目清理同事务移除两表及范围回执；先验失败回滚再验清理成功。代码回退保留新增数据，禁止遗漏研究图的旧清理器或部分选表恢复；数据回退使用同窗口整库与两文件根，不部署原型或发送外部消息。

## 固定修订私有视频升级、备份与恢复

F35为54→55表增量升级：停止旧写入及永久清理节点，同窗口保存完整数据库、两个私有文件根和外置配置；隔离副本启动后核对p_revision_video及三个索引，既有行/文件保持，新表初始为空。无需新依赖、配置、转码服务或外部连接，全局multipart限制保持原值。视频入口是成员固定预览“页面资料→视频说明”，菜单query/save仍与项目READ/EDIT相交，无分享或访客视频接口。

非空恢复样本必须包含原MP4、字幕、时间点及显式页面关联；按当前snapshot/preflight/export/runtime工具检查全55表、全部行摘要、精确引用及两类原文件根后再做真实HTTP读写、CAS、当前/已删回执重放和原字节下载。只恢复新表、抽取部分表或空表启动不代表备份恢复成功。范围/授权错误、缺文件、大小/hash/格式不符、路径或符号链接异常应在任何清理前失败；不要用旧清单修复已有videos目录。

保留期内软删保留视频和字幕，恢复核对同ID、配置版本、时间点、字幕元数据及原字节。永久清理经video-file持久队列逐个处理无当前视频/字幕引用的独立随机目录，失败沿现有重试退避；不要手动递归删除项目根。回退保留新表、回执和文件，禁止旧清理器遗漏新图。原文件损坏只能从已验证的同窗口备份恢复，不能由元数据重建。

MP4检查只证明支持范围内的容器/元数据合法，不证明完整解码、第三方播放器兼容或恶意软件扫描。发布验收另用最终JAR与生产UI实际验证浏览器播放、定位、字幕、原键响应丢失恢复、只读权限和390px交互。排障复用HTTP/SQL追踪与稳定prototype-hub/video检查点，不记录媒体、字幕正文、说明、令牌或原请求键，不新增驻留状态或MBean。


固定快照物化新增的独占目录仍在既有`projects/*/versions/*/site`及完整p_revision清单内，用配套导出脚本和 audit-storage 核对归属、大小和摘要；无需因元数据功能另升存储格式。备份必须包含完整数据库和全部保留修订目录，不能仅备current投影。可选商业模块若新增元数据，另运行其私有联合恢复图校验；基础清单不声明检查未知商业表。物化复制不继承用户附件/评审/批准，也不要求不存在的original.zip；已有prototype来源声明所引用ZIP仍必须完整备份。还原失败或审计不完整时不运行离线删除修复。

### Optional content modules

An installed provider may supply a localized project menu. Startup adds missing entries only under the enabled built-in product tree, using the packaged project permissions. Existing routes, disabled or customized entries and role grants remain unchanged. Review role menu selections after installation. Removing a provider leaves its menu configuration and data intact. Check provider availability before enabling new writes.

When a provider is missing, expired projects and versions of its type keep their files and capacity slots until the provider is reinstalled and its deletion listeners can run. Cleanup of prototype and UI design packages continues as before.

The base application builds and runs without optional content modules. Clone/install a provider only when needed and follow that module's runtime/font/limit instructions. The opt-in `design` Maven profile wires an independently cloned `prototype-design-manager` into bootstrap; it is not part of the public source export. Runtime processors must keep original uploads outside their public `site`, verify output paths and resource limits, and never inherit platform credentials. The base private source slot remains `original.zip` regardless of the imported content format; backup the entire owned version directory together with the database, including optional revision metadata. Do not expose storage roots or export-job directories as public static directories.
