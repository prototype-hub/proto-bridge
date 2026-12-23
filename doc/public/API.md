# API 与权限边界

API 文档由运行实例的 `/v3/api-docs`、`/swagger-ui.html` 提供，是否公开由部署策略决定。Nginx 默认将 `/api/` 转发给后端；兼容前缀由现有过滤器处理，不应在前后端重复拼接。

系统管理包括用户、组织、职位、角色/分组、菜单、权限、字典和系统配置；访问/系统日志可使用本地或 ES 存储。SSO/资产列表在独立版未装相应集成时返回空，不表示完整支持企业应用/资产模块。

用户详情、用户列表与本人资料中的 `type` 统一返回枚举对象，例如中文请求返回 `{"id":"normal","value":"normal","text":"普通用户"}`；管理员类型为 `admin` / `管理员`。`id` 保留兼容，`value` 为标准枚举值。`GET /user/detail/types` 返回这两类筛选选项。文本遵循现有请求语言上下文（如 `Accept-Language: zh-CN` / `en-US`）；前端默认发送中文，无语言头时沿用框架的 JVM 默认语言。筛选条件仍传 `normal`、`admin` 等字符串，账号创建和更新不开放类型写入。历史未知类型原样保留标识和文本，空类型按普通用户展示，读取不会改写存量数据。

本人个人资料及头像沿自助入口校验当前身份；品牌图片使用管理上传权限。前端菜单/按钮不是安全边界，所有管理写入、文件读取、分享与关联操作须由后端执行权限和数据范围校验。多角色授权合并/撤销、禁用状态、分页上限和初始化幂等应有回归。

`proto.admin.username` 指定的内置超级管理员，在当前持久化账号启用时自动拥有全部有效资源动作；`GET /authorize/me` 返回同一权限集合，新增有效资源不需给 ADMIN 角色补授权。其有效菜单和按钮不依赖角色菜单勾选，但仍受菜单启用状态和资源动作校验约束，并保留原有 owner/show 等元数据。停用资源不自动授权，其他 ADMIN 成员及 `type=admin` 账号仍按显式角色授权，可正常撤权。内置账号可修改姓名、密码和个人资料，但不能通过管理或原生接口改用户名、删除、禁用或移除其 ADMIN 绑定；这些冲突返回 409。启动会补回该配置账号缺失的 ADMIN 绑定，不改已有密码、状态或角色授权。项目和 License 的 ADMIN 例外仍要求当前真实有效的角色及绑定。

原型业务包括项目、逻辑版本、不可变修订、ZIP上传/更新、预览、页面树、Inspect与受控分享。分享/预览 URL 含能力密钥，禁止公开真实链接；错误与审计记录需脱敏。上传时验证 ZIP 大小/条目/深度、解压路径和内容类型，不执行包内安装脚本。

## 项目类型与角色授权

原型项目继续使用 \`prototype-hub-project\`、\`prototype-hub-version\`、\`prototype-hub-share\`。UI 设计和在线文档分别在 \`prototype-hub-\` 后增加 \`design-\` 和 \`document-\`，例如 \`prototype-hub-document-version\`。下文涉及共享接口的原型动作名均按实际项目类型替换。角色动作和项目成员范围必须同时满足。创建按请求类型校验，更新、版本、分享和内部预览根据持久化关联校验。公开分享仍单独校验分享凭据。

跨类型查询只返回当前动作获准的类型。列表、回收站、搜索和统计在计数及分页前收窄范围，版本分页行包含父项目的 \`projectType\`。省略项目类型时旧项目按原型处理。菜单调整不拆分部署容量。

升级时应配套更新宿主及已安装的前后端扩展。启动迁移识别旧内置菜单，不会根据原型授权自动授予扩展权限。管理员应在角色管理中复核各业务的查看和写入权限，特别是仅通过搜索或统计获得查询权限的旧角色。搜索、统计菜单仅提供入口。原型的版本查询和分享查询可单独勾选。新增与编辑沿用同业务的 \`save\` 动作。

## 项目与版本分页查询

管理页使用 `POST /prototype-hub/projects/_query` 和 `POST /prototype-hub/versions/_query`。版本查询可附加 `?projectId=…`；指定的项目仍须在当前账号可读范围内，否则返回 404。两个入口分别要求项目、版本的 `query` 动作，不因已经登录或加入项目而免除动作校验。

```json
{
  "pageIndex": 0,
  "pageSize": 20,
  "keyword": "首页",
  "sortBy": "createTime",
  "sortOrder": "desc"
}
```

| 字段 | 默认值与约束 |
| --- | --- |
| `pageIndex` | 默认 0，范围 0–10000；从零计页 |
| `pageSize` | 默认 20，范围 1–100 |
| `keyword` | 可选，最长 128 字符；去除首尾空白后对项目名称或版本名称作字面包含匹配，空白表示不筛选。匹配区分大小写，`%`、`_`、`\` 均为普通字符 |
| `sortBy` | 默认 `createTime`；仅接受 `createTime` 或 `name`，版本的 `name` 对应 `versionName` |
| `sortOrder` | 默认 `desc`；仅接受 `asc` 或 `desc` |

响应沿用统一封装，`result` 为 `{data,total,pageIndex,pageSize}`。`total` 只统计与 `data` 相同的当前项目授权范围和关键词条件；权限、空白 owner 的旧数据限制及筛选均在数据库计数和分页之前执行，不返回全局总量。排序同值时以 ID 升序保证稳定顺序。越界页保留请求页码与实际总量，`data` 为空；不会因客户端提供 `total`、`rePaging` 等值而改写范围或自动跳页。非法分页或排序参数返回 400。

分页响应保留原有项目角色、能力及版本修订信息；版本 `revisionCount` 仅对本页最多 100 个版本作一次分组统计，不读取修订文件清单。发布过的 `GET /prototype-hub/projects`、`GET /prototype-hub/versions?projectId=…` 继续返回数组，供既有调用方兼容；需要有界查询的新调用方应使用分页入口。

## 分组查询

以下项目读取入口可在原 JSON 中增加 `terms`，分页、排序和固定上下文保持原参数。节点使用标准 `{column,termType,value,type,terms}`；叶子默认 `termType=eq`，连接默认 `type=and`。纯组仅放 `terms`，叶子的 `terms` 可省略或为空。相邻条件 AND 优先于 OR，嵌套组保留括号，首个有效节点的连接符忽略。

| 入口 | 可编辑行字段 |
| --- | --- |
| 项目列表/回收站 | `name`、`archived`、`groupName`、`tag`、`favoriteOnly` |
| 版本列表/回收站 | `name`（映射版本名称） |
| 文案清单 | `keyword`（text/businessTerm/note 复合 LIKE）、`kind`、`hasRequirement` |
| 原始资产 `POST /assets/_query` | `search`（原路径） |
| 修订资料 | `materialType`（prototype/image/document/link，默认仍混合） |
| 元素说明/组件代码卡 | `keyword`（分别映射 title/alias） |
| 视口检查 | `category`、`result` |
| 页面追踪连线 | `keyword`（label）、`direction`（须提供固定 pageId） |
| 评审总览/逐页线程 | `state`；成员总览另支持 `assignment=mine/unassigned`，访客禁止该字段 |
| 页面交付 | `state` |
| 单源搜索 | COPY: text/businessTerm/note/pagePath；MATERIAL: fileName/sourceTool/sourceName/sourceNotes/textContent/materialType；FEEDBACK: text |

文本支持 `like/nlike/eq/not/in/nin/isnull/notnull`；复合 keyword 仅支持 `like`。枚举、布尔和标签 membership 支持 `eq/not/in/nin`。字段和枚举值沿各入口现有含义。`like/nlike` 区分大小写，`%` 匹配任意串，`_` 匹配一个字符，`\` 转义下一字符；结尾孤立转义符非法。文本操作数沿原入口长度上限，LIKE 额外允许用于 UI 外包的两个 `%` 字符。外部空串是实际空串比较，不代表省略；普通比较及负向比较都不命中 NULL，只有空值算子接受空/省略操作数。

原始树最大深度8、节点128、叶子64；数组须同类型且有1–64项。先计算原始规模再剪空组；省略、null、空根数组及纯空组不增加条件。未知字段、算子、选项、类型错误或超限返回400，不能静默丢条件。每个完整用户树作为一个 AND 组与当前权限、项目/版本/修订/页面、访客可见范围及显式旧 flat 条件共同执行，COUNT与分页共享谓词。标签/当前用户收藏由 EXISTS 判断，不会丢失无绑定的 OR 命中行或重复项目。

访客保障等级和全局搜索来源 `type` 仍为独立来源上下文，不参与行字段分组，也不跨来源合并结果。成员查询历史复用已有用户设置，公开分享不读写成员历史。

## Project covers

`POST /prototype-hub/projects/{id}/cover` accepts multipart `file` and returns `ProjectResponse`; `DELETE` at the same path removes the cover and returns the same response. Both require project save + current EDIT. Actual PNG/JPEG only, at most 5 MiB, at most 16384 pixels per side and 16 megapixels; SVG and browser filename/MIME claims are not trusted. Metadata create/update no longer accepts a new nonblank `cover` URL. An omitted/null/blank field preserves the stored cover; an unchanged persisted legacy URL remains accepted. Existing creation receipt replays retain their original fingerprint.

The response `cover` is a private relative `GET /prototype-hub/projects/{id}/cover/{imageId}` URL. This GET requires project query + current READ and serves only the project's current cover with `private, no-store`; load it through the authenticated API client. Legacy external URLs remain ordinary external images. New project clients create metadata before uploading and retain the created project ID when retrying a failed cover upload.

Replacement/removal queues the old owned image in the same database transaction. Soft deletion retains the cover throughout the existing 30-day retention period. Permanent cleanup first queues and clears its reference; the retained project root still consumes capacity until every queued file is deleted. External legacy addresses are never physical deletion targets.

## Project organization and private favorites

Project responses retain existing fields and add `groupName` (empty when unset), `tags` (deterministic name order), `archivedTime` (nullable Unix milliseconds), `organizationVersion`, `favorite` and `favoriteVersion`. Private fields always describe the current account, including ADMIN. List pages are enriched with bounded relation queries; published array GET stays an array containing all nondeleted projects.

`POST /prototype-hub/projects/_query` additionally accepts `archived?:boolean|null` (omitted/null all, false active, true archived), `groupName?:string|null` (omitted/null all; empty ungrouped), exact `tag?:string|null`, and `favoriteOnly?:boolean|null` (true only). These filters and current READ scope apply identically before COUNT/page. New UI requests active explicitly; version/recycle endpoints reject project-only filters. Published client `total/rePaging` hints remain ignored and never alter the true total or requested out-of-range page.

| Endpoint | Body and permission |
| --- | --- |
| `POST /prototype-hub/projects/_organization/options` | `{kind:'group'|'tag',keyword?,pageIndex?:0,pageSize?:20}`; project query + current READ; distinct nonblank names from accessible nondeleted projects, literal case-sensitive keyword, name ascending, real database total/page; independent of list filters |
| `PUT /prototype-hub/projects/{id}/_organization` | `{groupName?,tags,archived,expectedVersion,clientRequestId}`; project save + current EDIT; full shared replacement, without copying name/description/cover; save-only editors may write |
| `PUT /prototype-hub/projects/{id}/_favorite` | `{favorite,expectedVersion,clientRequestId}`; project query + current READ; private desired state, including viewers; no target user |

Options use page index0..10000 and size1..100. Shared group names have at most64 characters, tags at most32 each and at most10 submitted entries. Unicode whitespace ends are removed (`Character.isWhitespace`, `isSpaceChar`, BOM); blank groups clear, blank tags disappear, exact duplicates collapse, NUL is rejected, and no case/NFKC folding occurs. Tags have no stored presentation order or detached catalog. New mutation/options inputs reject unknown fields and wrong scalar types. JSON booleans are strict; counters are exact integers0..9007199254740991 and cannot increment at maximum. Missing legacy organization/personal state reads version0.

Each mutation uses its original printable ASCII1..128 `clientRequestId`. A retry must keep its original normalized payload, expectedVersion and key. Current identity/action/project access is rechecked before replay; identical original requests return the current state without restoring obsolete labels/archive/favorite values. A reused key with different content or a new stale CAS request returns409. Do not generate a fresh key or automatically retry an unknown write. Favorite=false rows preserve their independent version; personal writes do not alter project updatedAt or shared organizationVersion.

Archive is organization only: existing reads, edits, previews, shares, feedback, statistics and retained-root quota remain unchanged. Soft deletion/recovery preserves organization and favorites; permanent project/account cleanup removes applicable relations. Project covers use the upload contract above; existing external cover URLs remain readable but the backend never fetches them.

## 固定修订资料与人工来源

内部成员可在 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/materials` 管理固定修订资料。查询和下载要求版本 `query` 动作与当前项目 READ；新增、维护、删除要求版本 `save` 与项目 EDIT。分享凭据和 guest 身份不能访问该入口，替换当前修订也不会移动旧资料。

| 请求 | 输入与行为 |
| --- | --- |
| `POST /_query` | JSON `{pageIndex:0,pageSize:20,materialType?:"prototype"\|"image"\|"document"\|"link"}`；省略类别返回混合资料；页号0–10000、页大小1–100，数据库按创建时间倒序、ID升序稳定分页 |
| `POST` | multipart `file`，可选 `sourceTool/sourceName/sourceUrl/sourceNotes`，推荐发送 `Idempotency-Key`；创建私有图片或文档 |
| `POST /links` | JSON来源字段及 `clientRequestId`；`sourceName`为必填链接标题、`sourceUrl`为必填HTTP(S)目标；无文件上传或占位文件 |
| `POST /prototype-source` | JSON来源字段及 `clientRequestId`，为旧修订补录人工来源；至少一个来源字段非空，原ZIP必须实际存在；每修订最多一条当前原型来源 |
| `PUT /{materialId}` | JSON完整来源字段、`expectedVersion`、`clientRequestId`，CAS替换来源；文件/原型来源省略字段表示清空，不改变载荷；独立link仍须提交非空标题及合法目标 |
| `POST /{materialId}/_delete` | JSON `{expectedVersion,clientRequestId}`；删除图片/文档后持久排队回收文件；原型类别只删除声明，保留修订和原ZIP；link仅移除关联，不访问或删除外部内容、不排文件清理 |
| `GET /{materialId}/content` | 当前READ授权后交付原字节，强制attachment、nosniff、sandbox和private no-store，不使用公共静态地址 |
| `GET /{materialId}/preview?page=0` | 当前query与READ授权后，将固定PDF显式一页绘为PNG；page为0–99整数，默认0，不预绘其他页面 |
| `GET /{materialId}` | 当前query与项目READ交集直接读取唯一资料元数据，不依赖资料分页，不含正文；private no-store |
| `GET /{materialId}/text` | 当前query与项目READ交集读取唯一资料的派生纯文本和状态，不依赖资料分页；private no-store |
| `POST /{materialId}/text/_extract` | 当前query/save与项目EDIT交集显式准备或重试旧资料正文；不接收文件、URL或额外作用域，private no-store |

资料响应包含 `id/projectId/versionId/revisionId/materialType/fileName/mediaType/fileSize/sha256`、四个来源字段、`configVersion/createdBy/updatedBy/createdAt/updatedAt`，末尾追加 `textStatus/textCharacterCount/textExtractedAt/textExtractorVersion`，不返回存储路径或正文。来源声明ID与修订ID不同；删除后重新声明使用新ID，旧请求不能覆盖或指向新声明。未记录的旧修订没有原型来源行，不能推断历史工具。来源工具和名称分别最多80/200字符，备注最多2000；地址最多2048且仅接受无用户凭据的绝对HTTP/HTTPS，服务端不抓取。所有来源均由成员声明，不代表认证来源或官方集成。

独立链接的 `materialType` 为 `link`，四个公开文件字段 `fileName/mediaType/fileSize/sha256` 均为null；标题使用 `sourceName`，不呈现为0字节附件或伪造摘要。标题和目标去首尾空白后必填，目标必须有host、无用户凭据/控制字符/空白，端口省略或1–65535。原三种资料的可选来源字段规则保持。每修订最多100条独立链接，不消耗原100份图片/文档或200MiB预算。链接创建、维护、删除均使用当前账号、固定范围和原幂等/CAS机制；`clientRequestId`为1–128个非空白可打印ASCII，未知结果保留原键和完整输入，同键改语义或删除后重放旧创建返回409，不复活资料。

链接 `GET /content` 返回400 `PROTOTYPE_HUB_MATERIAL_TYPE_UNSUPPORTED`，不重定向；`GET /text` 和有query/save与EDIT权限的显式提取均返回UNSUPPORTED，不进入文件路径或解析线程。目标仅供用户明确打开HTTP(S)外链，不嵌入、不后台抓取标题、图像或正文，也不证明目标存在、可信或由平台管理。已交付客户端的目标地址和原始文件字节不能撤回。

PDF视觉预览只支持document＋application/pdf。原件先验证安全路径、实际大小与SHA256，worker只读这些已验证字节的私有临时副本。每次仅静态绘制所选页，不运行PDF脚本、链接动作、表单或附件，不请求远程资源；生成PNG不缓存、不入DB或持久存储。完成后再次检查当前账号、query、READ、固定父归属及资料仍存在，然后返回image/png，带 `X-Preview-Page/Pages/Width/Height` 整数header、固定inline文件名preview.png、private/no-store、nosniff及CSP sandbox/default-src none；原content字节、摘要及attachment行为不变。

视觉预算为原件20MiB、总页数100、固定96dpi、所选页几何finite且正数、输出每边最多4096且最多4000000像素、PNG最多16MiB。两个请求槽满返回429；I/O及绘图在FileWork锁外，独立子JVM限制128MiB堆、64MiB元空间、单CPU，启动后最多等待30秒，之后强杀并最多等待2秒回收；预算不含FileWork排队。取消不再启动排队worker，已启动worker终止并清理私有临时输入/输出后释放槽，不进行全量渲染或后台预览。

预览失败使用 `PROTOTYPE_HUB_MATERIAL_PREVIEW_` 前缀：非PDF为400 UNSUPPORTED，非法或超实际页为400 PAGE_INVALID，坏PDF为422 INVALID，加密为422 ENCRYPTED，输入/页数/几何/像素/输出/等待预算为413 LIMIT_EXCEEDED，槽满为429 BUSY。原件缺失或摘要不符仍404 `PROTOTYPE_HUB_MATERIAL_FILE_MISSING`；资料行或归属不存在为404 `PROTOTYPE_HUB_MATERIAL_NOT_FOUND`。不把失败当成功空图、不返回部分PNG。当前仍有权且原件可用时可选既有正文或下载，这两者不代表视觉预览成功。

原有版本ZIP创建、替换接口增加上述四个可选multipart来源字段，绑定实际生成修订并与修订原子提交。全部省略保留旧行为；旧创建回执指纹保持兼容。重复创建键必须保留完整文件和来源，文件或来源变化返回409；未知结果重试保留原键，CAS冲突先重新读取，不能自动换键重复提交。

接受PNG/JPEG图片（实际解码、最多5MiB、每边不超过16384且不超过1600万像素）以及PDF、UTF-8 txt/md、无宏DOCX/XLSX/PPTX文档（最多20MiB）。文件名、签名、UTF-8或Office容器不匹配返回400，不接受HTML/SVG/rp或通用归档；不执行Office、宏、公式或外部关系，不渲染文档。每个固定修订最多100份图片/文档、总计200MiB，属于资源安全边界，独立于项目/逻辑版本授权额度。超单文件返回413，修订资料预算或CAS冲突返回409，缺失或摘要不符的原文件返回404。

新文档上传自动准备正文；旧文档只在EDIT成员显式调用提取端点时准备，不后台全库回填。正文端点返回 `{id,status,content,characterCount,extractedAt,extractorVersion}`。旧文档状态为 `NOT_EXTRACTED`；图片和原型声明为 `UNSUPPORTED`。提取状态为 `READY/EMPTY/UNSUPPORTED/ENCRYPTED/LIMIT_EXCEEDED/FAILED`：只有READY返回正文，其余 `content` 为空串、计数为0，失败不妨碍原文件下载。计数按Unicode码点；内存预算最多200000个UTF-16单元，超限整份返回LIMIT_EXCEEDED，不静默截断。`extractedAt` 为实际完成Unix毫秒、`extractorVersion` 为规则版本；尚未提取时均为空。相同规则已成功或为空的不可变文件可安全重复读取；规则升级或旧失败允许显式重新提取。

TXT/MD按UTF-8原文读取，不执行Markdown；DOCX读取正文段落和表格文字；XLSX按工作簿顺序读取工作表名及已存储的字符串、单元格值，不计算公式或编造缺失缓存；PPTX按演示文稿关系顺序读取幻灯片文字。OOXML禁DTD、实体及外部读取，单XML最多4MiB、合计最多12MiB。PDF只取最多100页的文本层，不运行脚本或OCR；扫描文档无文本为EMPTY，加密文档为ENCRYPTED。PDF提取在128MiB堆、64MiB元空间及单处理器的独立短命JVM中执行，子进程启动后最多等待30秒；到期强制终止，并最多等待2秒回收。此等待预算不含FileWork排队和启动前工作。文件I/O和解析在FileWork锁外执行。新上传保留既有save与EDIT准入及创建事务，自动正文属于同次创建的派生数据，不额外授予query或正文读取权。旧资料显式提取在发布前短事务重验当前账号、query/save、EDIT及固定资料仍存在，只更新派生正文，不改变来源CAS或原文件字节。

## 项目成员与授权

项目数据按持久化归属隔离。项目、版本、页面树、上传/替换、分享管理及内部预览均先由 hsweb 检查通用资源动作，再与当前项目角色取交集；前端按钮显示不能代替后端授权。关联版本、分享 ID 由后端回溯其真实项目，不信任客户端额外传入的 projectId。非成员按不存在返回 404，项目内角色不足返回 403。

| 项目角色 | 项目范围内能力（仍须具备相应通用动作） |
| --- | --- |
| `viewer` | 查看项目、版本、页面树及换取内部预览凭证 |
| `editor` | 只读能力，修改项目资料、上传/替换/删除版本及管理公开分享 |
| `owner` | 编辑能力，管理成员及删除空项目 |
| `admin` | 有效 ADMIN 角色的显式平台例外，管理访问由审计记录；账号名称或 `type=admin` 不授予该例外 |

新建项目的当前用户成为 owner；`createdBy` 继续表示历史创建者。项目响应增加 `ownerId`、当前 `role`、`claimRequired` 和 `capabilities`（`read/edit/manageMembers/deleteProject/manageShares`）。owner 字段为空的待认领项目仅管理员可见，不会因自动建表而向全员开放；owner 停用时允许管理员重新认领，其他有效成员仍按原角色访问。旧库迁移及认领流程见[数据说明](DATA.md#项目归属迁移与认领)。

| 请求 | 行为与授权 |
| --- | --- |
| `GET /prototype-hub/projects/{id}/members` | owner/admin 查询成员，响应 `[{userId,name,username,role}]`，包含 owner |
| `PUT /prototype-hub/projects/{id}/members/{userId}` | owner/admin 添加或调整 `{"role":"editor"}` / `{"role":"viewer"}`；目标须为有效用户 |
| `DELETE /prototype-hub/projects/{id}/members/{userId}` | owner/admin 撤员；不能借成员接口改写或移除 owner |
| `GET /prototype-hub/projects/{id}/member-candidates?keyword=…` | owner/admin 搜索有效用户，名称或用户名忽略大小写作字面包含匹配，`%`/`_` 不作通配符；按用户名、ID 稳定顺序最多返回 20 个 `userId/name/username`，不返回密码或联系资料 |
| `POST /prototype-hub/projects/{id}/claim` | ADMIN + 项目 save；`{"userId":"…"}` 为无可用 owner 的项目指派有效用户，不覆盖活跃 owner |
| `POST /prototype-hub/projects/_ownership-migration` | ADMIN + 项目 save；`{"apply":false}` 只预检，`true` 显式幂等回填；响应 `scanned/assigned/pending/unchanged` |

删除账号会同步清除其成员和预览授权；原所有项目进入待认领。同名重建账号不会自动继承原归属，需管理员显式认领或重新添加成员。

普通成员不能通过自己的项目角色获得平台用户管理、任意角色授权或其他项目的数据访问。公开分享是一项独立外部授权：撤员会撤销内部凭证，但不会自动撤销已经创建的公开分享；要阻止持有公开链接者继续访问，应暂停、永久撤销或删除对应分享。

## 内部预览凭证

`POST /prototype-hub/versions/{id}/preview-session` 在当前成员和 `prototype-hub-version.query` 校验后返回 `{runtimeBaseUrl,previewUrl,expiresAt}`，有效期 5 分钟。同一用户/版本最多保留 8 个凭证，旧凭证会被裁减；不要将这些 URL 放进公开日志或 Issue。版本列表、详情、上传和替换响应中的 `runtimeBaseUrl`、`previewUrl` 保留为 null，不再随普通查询发放长期匿名访问能力。

凭证固定签发时的不可变 `revisionId`；默认入口解析当前修订，也可通过下节的修订入口选择历史。每次运行文件读取都会重新校验账号、通用版本查询权限、当前项目归属及授权代次。撤员后重新加入不会复活旧凭证，调整成员也会使此前内部凭证失效；更新 ZIP 后旧凭证在剩余有效期内继续读取原修订，既不会漂移到新内容，也不因此获得其他修订权限。到期后前端可在当前身份下重新获取，失败时清除原预览上下文。已经返回浏览器的内容无法远程收回。

持久化旧 `previewKey` **立即停止授权**。旧的内部嵌入 URL 需从管理平台重新打开换取短期凭证；前后端须配套部署，不能混跑仍接受长期 key 的旧后端节点。公开分享使用自身的 token/accessKey 与有效期，仍沿独立公开入口访问。所有原型运行文件维持 `no-store`、`no-referrer` 与 opaque sandbox，不注入平台令牌、不开放 `allow-same-origin`。

## 根文档 Inspect 测距与样式快照

现有成员预览和授权分享可在 Inspect 模式显式选择根文档元素 A/B，读取文档坐标系中的外接矩形（CSS px，保留两位小数）。每轴区间之间有正间隔时显示间距，否则显示重叠量；零表示相接。它不代表设计源标注、两个点的直线距离或跨 iframe 坐标。HTML/SVG 渲染元素可选，脚本、样式、检查浮层和 frame 元素排除；选择子 iframe 区域返回不可用。支持鼠标选择及根页面选择层中的方向键、Enter 和 Escape。旧递归单元素 Inspect 与根页面反馈位置协议保持独立。

新只读通道使用 `PROTOTYPE_INSPECT_TOOL_COMMAND` / `PROTOTYPE_INSPECT_TOOL_EVENT`。命令严格包含 `type/channel/generation/action/resourcePath/prefixLength`；`action` 为 `ready/pick/summary/clear`，仅 `pick` 另含必填 `slot:A|B`。`channel` 为 16–128 位字母、数字、下划线或连字符，`generation` 为 1–2147483647 整数且同通道递增；路径与根页面反馈位置一致，要求当前 encoded 相对路径精确匹配、无 query/hash。根脚本只接受直属父窗口与脚本地址推导的平台来源，不接受其他 frame 或来源发起的新通道请求。`ready` 可独立握手，`pick/summary` 只在 Inspect 已启用时执行。

事件只包含 `type/channel/generation/status`，`selected` 时另含 `selection:{slot,tagName,id,rect:{x,y,width,height}}`，`summary` 时另含 `summary:{visited,truncated,colors:[{value,count}],fonts:[{family,size,weight,lineHeight,count}]}`。其余状态为 `ready/stale/cancelled/unavailable`，不附其他载荷。元素标签最长 64 字符、ID 最长 256 字符；坐标为有限数且绝对值不超过 1000000，宽高为正且不超过 1000000。新通道不传 HTML、表单值、平台或分享凭据、身份和反馈正文。

样式快照只在显式读取/刷新时扫描当前根文档：最多访问 2000 元素、100ms 扫描预算，最多各 100 种颜色和字体组合，每字符串最多 256 字符；隐藏节点也消耗访问预算。任何访问、时间、种类或字符串上限触发均标记 `truncated`，不能视为完整枚举。只统计外接矩形非零、display/visibility 可见的元素，包含根文档屏幕外元素，不进入子 frame 或 shadow DOM，也不统计检查浮层、head 资源、script/style。

颜色计数为满足条件的计算样式属性出现次数：有直接非空白 Text 子节点的元素计文字色；计背景色；四边框各按非零宽度且样式不是 none/hidden 时单独计色。所有完全透明色均排除，四边同色计四次。字体对有直接文字的元素按计算出的 `family/size/weight/lineHeight` 精确组合计数，每元素一次。列表按次数降序、相同次数按稳定字符串键排序。字体族字符串不证明实际加载字形或设计 token；颜色计数不代表像素、元素总数或最终合成颜色，不重建祖先 opacity、遮挡、伪元素、图片或 Canvas 内容。

外壳逐次校验当前根 `contentWindow`、opaque `null` 来源、当前通道/代次和页面运行上下文。握手与快照请求有 3 秒期限；选择请求先回 `ready`，其后的人工选择不受该期限限制。迟到、非法、越界或不匹配状态的事件丢弃；重试用新代次。切页、修订/运行地址/授权替换或退出 Inspect 清除工具状态；清空操作同时清除 A/B 和快照，不恢复旧缓存。旧脚本不支持新握手时显示不可用，仍可使用原单元素检查。

DOM 子树变化、窗口尺寸、字体加载、样式表加载及 transition/animation 事件会使结果失效；已选择元素另以有限矩形检查识别移动、缩放、替换或断开。失效后须重新选择/读取，不静默沿用数值。仅通过 CSSOM 改动且没有对应事件的样式变化不保证连续跟踪，应显式刷新；这是当前运行时快照，既不证明任意原型脚本可信，也不扩大预览/分享授权。结果只留在当前外壳内存，无新 Java API、数据库或持久化设置。

## 不可变修订与更新冲突

`versionId` 表示逻辑版本，`revisionId` 表示一次已校验发布的文件快照。版本响应包含 `currentRevisionId`、本响应所属 `revisionId`、历史数量 `revisionCount` 和 `migrationRequired`；通常两个 ID 相同，创建回执重放时可能不同。修订响应包含 `id/projectId/versionId/versionName/description/entryFile/manifestSha256/fileCount/totalBytes/createdBy/createdAt`，名称和说明保留上传时值，不返回内部存储路径或完整清单。

| 请求 | 行为 |
| --- | --- |
| `GET /prototype-hub/versions/{id}/current-revision` | 解析当前修订身份 |
| `GET /prototype-hub/versions/{id}/revisions?after=…&limit=50` | 历史数组，按创建时间和 ID 倒序；`limit` 为 1–100，`after` 必须属于该逻辑版本 |
| `GET /prototype-hub/versions/{id}/revisions/{rid}` | 固定修订元数据 |
| `GET /prototype-hub/versions/{id}/revisions/{rid}/pages` | 发布时保存的页面树 |
| `POST /prototype-hub/versions/{id}/revisions/{rid}/preview-session` | 换取固定修订的五分钟内部预览 |

这些入口沿用 `prototype-hub-version.query` 与当前项目读取范围，不能通过拼接其他项目或逻辑版本的修订 ID 越权。页面树新增 `pageId=SHA256(规范化相对路径 UTF-8)`；页面身份是 `(revisionId,pageId)`，相同路径跨修订不表示相同业务状态。当前 `/versions/{id}/pages`、默认预览及省略修订的新建固定分享均解析当前修订。

更新 multipart 可增加 `expectedRevisionId`，值取用户开始更新时的 `currentRevisionId`。省略时服务端也会在接收和文件校验前捕获当前指针；最终短事务重新检查权限和指针，仅一份并发更新可成功。冲突返回 409 / `PROTOTYPE_HUB_VERSION_CONFLICT`，需刷新后明确重新选择，不能自动覆盖。ZIP、清单或数据库提交失败时保留上一修订与文件；取消 HTTP 不等于取消已经提交的更新。成功更新保留历史文件，不再删除上一目录。

新建公开分享默认固定创建时的当前修订；也可按下节选择历史修订或显式跟随最新。删除项目和逻辑版本使用软删除，契约见下节；不提供删除单修订的入口。

历史版本没有 `currentRevisionId` 时，列表和详情可显示 `migrationRequired=true`；当前修订、页面、更新及新建分享返回 409 / `PROTOTYPE_HUB_REVISION_MIGRATION_REQUIRED`。无修订绑定的旧公开分享不可用，旧内部会话不再授权。管理员在停写并完成联合备份后调用 `POST /prototype-hub/versions/{id}/revision-migration`，请求 `{"apply":false}` 预检、`true` 显式幂等迁移；需要有效 ADMIN 和版本 save。响应为 `versionId/migrationRequired/revisionId/manifestSha256/fileCount/totalBytes/sharesToBind/receiptsToBind/applied`，`migrationRequired` 表示操作完成后状态，两个数量表示操作前待绑定数量。详细升级步骤见[数据说明](DATA.md#不可变修订与旧内容迁移)。

## 固定修订交付包质量报告

`GET /prototype-hub/versions/{id}/revisions/{rid}/quality` 按保存清单及该固定修订的实际 HTML/CSS 字节检查交付包。沿用 `prototype-hub-version.query` 与当前项目读取范围；活动父项目、逻辑版本和修订必须精确关联，不接受公开分享证明，也不将历史目标替换成 current。每次请求重新鉴权，不保存报告或修改文件。

统一响应的 `result` 包含 `versionId/revisionId/manifestSha256/entryFile`、`summary`、`limits`、`complete` 和 `findings`。客户端对这份有界结果分页，并在本地生成 JSON、真实 XLSX 或 DOCX，不调用额外下载接口或重新扫描；三种格式均保留同一份已显示结果的全部保留问题、计数、检查预算及未检查范围，无访问令牌、内部存储根路径或完整 manifest。导出前调用既有 `GET /prototype-hub/versions/{id}/revisions/{rid}` 重新校验当前读取权限，并核对固定修订、版本和清单摘要；该元数据读取不触发质量扫描。权限失效或身份不符时不导出，切换目标或账号后丢弃旧报告。已下载的文件不提供远程撤回。

| 字段 | 含义 |
| --- | --- |
| `summary.files/scannedDocuments/scannedBytes/checkedReferences` | 清单文件数、已解析 HTML/CSS 文档数及字节数、已处理静态引用数；引用数包含显式列出的未检查类别 |
| `summary.errors/warnings/findingsTotal/omittedFindings/skippedDocuments` | 去重后的错误、警告、问题总数、因结果上限省略数，以及无法完整读取/解析的文档数 |
| `summary.uncheckedReferences` | `external/rootAbsolute/fragment/unsupportedScheme` 四类未核验引用计数；外部、站点根地址、片段和非文件协议不表示已检查成功 |
| `limits` | 单文档 `maxTextBytes=2097152`、累计 `maxTotalTextBytes=33554432`、最多 `maxReferences=100000` 个引用和 `maxFindings=1000` 条问题；客户端不能提高上限 |
| `findings[]` | `code/severity/sourcePath/targetPath/reference`；均以纯文本展示，原始引用最多 1024 字符，按来源、代码、目标和引用稳定排序 |

问题代码为 `entry_missing`（入口缺失）、`file_missing`（清单文件实际缺失）、`missing_resource`（资源引用缺失）、`broken_internal_link`（内部页面链接无目标）、`chinese_path`（中文路径兼容性提示）、`text_unreadable`（无法解析文本）、`document_limit/reference_limit/findings_limit`（对应预算限制）以及 `invalid_reference`（无法安全解析的本地引用）。级别为 `error` 或 `warning`；中文路径本身不阻止预览或判为错误。

`complete=true` 只表示声明的本地静态检查已完成，允许存在已报告的问题；预算耗尽、文件缺失/无法读取或省略问题时为 false。外部 URL、根绝对地址、片段目标和非文件协议单独计为未检查，不因这一计数将 complete 强制改为 false。平台注入的 Inspector 脚本不计作交付包缺失资源。报告不发送网络请求、不执行 JavaScript，也不证明动态链接、交互状态或业务流程正确；它不替代上传安全、ZIP 路径检查或人工验收。

损坏或不支持的清单返回 400 / `PROTOTYPE_HUB_MANIFEST_INVALID`；未登录 401，缺通用查询动作 403，目标不存在/跨范围/已软删 404，未迁移版本 409。磁盘内容缺失作为报告问题返回，不能给出“全部通过”的结论。

## 同版本修订比较

`GET /prototype-hub/versions/{id}/revisions/_compare` 比较同一活动逻辑版本的两个明确修订。它沿用 `prototype-hub-version.query` 与当前项目读取权限，不增加菜单或权限项；公开分享不提供比较或额外历史授权。

| 参数 | 默认值与约束 |
| --- | --- |
| `leftRevisionId`、`rightRevisionId` | 必填、非空且均属于路径中的版本；允许相同修订，不回退到 current |
| `pagesPageIndex`、`filesPageIndex` | 分别从 0 计页，非负 |
| `pagesPageSize`、`filesPageSize` | 分别默认 50，范围 1–100 |
| `includeUnchanged` | 默认 false；true 时包含未变化项 |

统一响应的 `result` 包含 `versionId`、`left/right` 修订元数据、`summary.pages/files` 的 `added/removed/changed/unchanged` 完整计数，以及 `pages/files` 两个独立的 `{data,total,pageIndex,pageSize}`。`total` 统计应用 includeUnchanged 后的行数，summary 始终统计全部路径；结果按区分大小写的相对路径升序，越界页为空，不自动重定位。

变化方向为 left → right。文件以清单中的精确路径配对，同路径 SHA-256 或字节数不同为 changed；文件项两侧包含 `size/sha256/mediaType`，仅单侧存在时另一侧为 null。页面排除文件夹节点，但继续遍历其子节点及具有子节点的页面，同路径仅取第一个别名；名称或对应文件内容变化为 changed。页面项两侧保留 `pageId/name/path`，旧合法清单的 null pageId 不会被伪造补齐。它不识别重命名、不作语义或像素级比较，也不修改当前修订。

两侧预览分别通过既有固定修订会话接口新取凭证，并保持各自选页、到期处理和 opaque sandbox。可分享的管理端比较定位只携带版本、修订及页面标识，不携带 token、accessKey 或预览 URL；定位本身不授予读取权限。

非法参数或损坏清单返回 400，未登录返回 401，缺少通用动作或项目内角色不足沿既有规则返回 403；修订不存在、关联其他版本/项目或目标已软删返回 404，未迁移版本返回 409。每次比较重新校验当前授权和目标状态；保留数据及旧预览 URL 不扩大读取范围。

## 固定页面工作项引用

成员可在固定修订的选定页面手工保存工作项 HTTP/HTTPS 地址与纯文本备注，不抓取链接内容、不向外部系统发送消息，也不改变项目授权。

| 请求 | 输入与结果 |
| --- | --- |
| `POST /prototype-hub/versions/{id}/work-items/_query` | 必填 `revisionId/pageId`，`pageIndex` 默认0、范围0–10000，`pageSize` 默认20、范围1–100；返回标准 `{data,total,pageIndex,pageSize}` |
| `POST /prototype-hub/versions/{id}/work-items` | 必填 `revisionId/pageId/url/clientRequestId`，可选 `note`，返回新引用 |
| `PUT /prototype-hub/versions/{id}/work-items/{itemId}` | 创建字段加必填 `expectedVersion`，更新地址与备注 |
| `POST /prototype-hub/versions/{id}/work-items/{itemId}/_delete` | 必填 `revisionId/pageId/expectedVersion/clientRequestId`，成功返回true |

响应为 `id/projectId/versionId/revisionId/pageId/url/note/configVersion/createdAt/updatedAt`。查询要求 `prototype-hub-version.query` 与当前项目READ；增改删要求 `prototype-hub-version.save` 与当前项目EDIT。没有公开分享或guest接口，普通项目viewer只读。每次请求及幂等重放均重新检查当前账号、项目、版本、固定修订及清单页面；上传新修订不会迁移旧引用。

地址最长2048字符，只允许带有效host的HTTP/HTTPS，不接受账号信息、控制/空白字符及超范围端口；备注最长2000字符，省略/null解释为空字符串，客户端按纯文本显示。`clientRequestId` 为1–128个非空白可打印ASCII字符，同一账号、操作和固定页面内用于持久去重；原始键及请求内容不写入回执。创建版本为0，更新CAS递增；过期版本返回409 / `PROTOTYPE_HUB_WORK_ITEM_CONFLICT`。相同键改变内容返回409 / `PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT`，原成功键重放返回当前引用；引用已删除时旧创建/更新键冲突，不复活数据，删除键仍可重放true。网络结果未知时保留原键，先刷新核对，再由用户决定重试。

非法输入返回400，未登录401，缺动作或当前项目角色不足403，未绑定项目、目标不存在、跨范围、已软删或页面不在固定清单中404。引用随版本软删保留，恢复后重新按当前权限读取；30天永久清理时与修订及其回执同事务删除。手工删除引用即时删除该行，不删除任何外部工作项。

## 固定页面人工交付状态

交付状态是内部成员明确维护的人工结论，与上传成功、正式批准、线程解决及通知相互独立。每个固定修订的真实页面只有一条当前状态；未维护页面返回 `state:null`、`configVersion:0`、空理由及空负责人/更新时间，读取不建行。新修订不继承旧状态，旧修订继续保留原结论。

集合路径为 `/prototype-hub/versions/{versionId}/page-deliveries`：

| 请求 | 输入与结果 |
| --- | --- |
| `GET /{pageId}?revisionId={revisionId}` | 必填固定修订，返回该页当前状态或明确未设置 |
| `PUT /{pageId}` | `{revisionId,state,assigneeId,reason,expectedVersion,clientRequestId}`；保存整份人工结论 |
| `POST /_query` | `{revisionId,state?,pageIndex:0,pageSize:20}`；只分页已设置状态的页面 |
| `POST /_candidates` | `{revisionId,keyword?,pageIndex:0,pageSize:20}`；当前项目负责人候选，返回 `{userId,name}` |

响应为 `{projectId,versionId,revisionId,pageId,pageName,pagePath,state,assignee,reason,configVersion,updatedAt}`。`pageName/pagePath` 由服务器首次保存时从不可变清单取快照，不接受客户端覆盖；列表不重建完整页面目录。`assignee` 为null或 `{userId,name,available}`，`updatedAt` 为Unix毫秒或null。`state` 只接受精确的 `DRAFT/READY/IN_PROGRESS/DONE`，任意四态均可人工设置，不自动转换。理由最多2000字符，省略/null规范为空串，按纯文本显示。

负责人只能选当前项目启用的所有者、编辑者或查看者；全局ADMIN若不是项目成员也不能作为候选。被指派不授予编辑或其他权限。成员撤除、账号停用或所有权变化后保留当时姓名，`available:false`；下一次新保存必须清除或重选合法目标，不自动转派。已提交原请求的精确重放仍可恢复结果，不因原负责人失效而失败，也不会重新写回旧负责人。

详情/列表要求 `prototype-hub-version.query` 与当前项目READ；保存/候选要求 `prototype-hub-version.save` 与EDIT，不要求成员管理动作。每次请求及重放重新检查当前账号、动作、活动项目/版本与固定修订，详情/保存同时验证真实清单页面。分享、访客及匿名均无此接口。页码为JSON整数0–10000，每页JSON整数1–50，越界页保留真实total并返回空data；列表先按修订/状态过滤，再按 `updatedAt DESC,pageId ASC` 在数据库计数分页。候选按姓名字面包含筛选，不解释 `%/_` 为通配符，再按姓名、用户ID升序分页；keyword最多100字符。

`expectedVersion` 是必填非负JSON整数。首次保存期望0并返回1，之后每个新成功请求加一；陈旧版本、首次创建竞争及版本溢出返回409 / `PROTOTYPE_HUB_PAGE_DELIVERY_CONFLICT`。`clientRequestId` 为1–128个非空白可打印ASCII字符，同一账号/固定页面内持久去重；同键改变任一保存输入返回409 / `PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT`。精确重放返回当前行，可能已包含后续更新，不重复递增、不恢复旧值。网络结果未知时保留原键及完整输入，以同一PUT确认/重试；单独GET只能读取当前状态，不能证明原请求是否提交。

非法或失效负责人返回400 / `PROTOTYPE_HUB_PAGE_DELIVERY_ASSIGNEE_INVALID`；字段、长度与分页错误返回标准400，未登录401，动作或角色不足403，未绑定/不存在/软删/跨范围404。保存与回执同事务；软删与恢复保留结论，30天永久清理版本时同事务清除状态和相关回执。没有通知、外部待办或自动审批副作用。

## 固定页面人工视口自测

内部成员可在固定修订的真实叶子页面记录人工场景、CSS视口及观察结论。接口不执行原型、不抓取DOM、不截图或上传附件，也不推断测试结果；分享和guest没有该入口。

以下集合路径为 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/pages/{pageId}/viewport-checks`：

| 请求 | 输入与结果 |
| --- | --- |
| `POST /_query` | `pageIndex` 默认0、范围0–10000，`pageSize` 默认20、范围1–100；可选 `category/result`；返回标准 `PagerResult` |
| `POST` 集合 | 下列场景字段与 `clientRequestId`；返回完整记录 |
| `PUT /{checkId}` | 场景字段、`clientRequestId` 与必填 `expectedVersion`；CAS替换记录 |
| `POST /{checkId}/_delete` | `clientRequestId/expectedVersion`，成功返回true |

场景字段：必填整数 `viewportWidth/viewportHeight` 各240–3840；整数 `viewportScale` 默认100、范围25–200，只改变舞台显示大小，不改变CSS视口或DPR。必填 `category` 为 `normal/empty/loading/permission/boundary/error`，必填 `title` 1–120、`expected` 1–2000字符。`steps/observed/evidence` 为0–2000字符的可选纯文本，省略/null保存为空串。`result` 默认 `untested`，可选 `passed/failed`；后两者必须填写非空白 `observed`。同标题和视口可以重复。

响应包含 `id/projectId/versionId/revisionId/pageId`、全部场景字段与 `configVersion/createdAt/updatedAt`。输入及数据库中的 `category/result` 为稳定小写字符串，响应为 `{value,text}` 枚举对象，`text` 按请求语言显示，例如 `{"value":"untested","text":"未测"}`；不是自动验收状态。列表在数据库按 `createdAt DESC,id ASC` 分页并筛选，越界页为空；外层沿用标准 `result` 包装。

查询要求 `prototype-hub-version.query` 与当前项目READ；增改删要求 `prototype-hub-version.save` 与当前项目EDIT，viewer只读。每次请求和回执重放均重新检查当前账号与授权、活动项目/版本、明确修订及其真实页面，不回退当前修订。上传新修订不会迁移旧记录；软删除保留，恢复后重验权限，永久清理时同事务移除记录与回执。

`clientRequestId` 为1–128个非空白可打印ASCII字符；未知提交结果保留原键和完整输入。创建版本为0，CAS更新递增；过期版本返回409 / `PROTOTYPE_HUB_VIEWPORT_CHECK_CONFLICT`，同键异内容返回既有409 / `PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT`。重放读取当前记录；已删除记录的旧创建/更新键不能复活它，原删除键可重放true。不存在返回404 / `PROTOTYPE_HUB_VIEWPORT_CHECK_NOT_FOUND`，普通字段与组合校验返回400 / `BAD_REQUEST`，非整数JSON类型沿WebFlux返回400 / `HTTP_400`；其他身份、范围和授权错误沿既有接口规则。

## 项目与版本软删除

`DELETE /prototype-hub/versions/{id}` 保留逻辑版本、当前指针、全部修订、创建回执与文件，在原事务锁边界内写入 `deletedTime`（Unix 毫秒）。`DELETE /prototype-hub/projects/{id}` 同样保留项目与成员谱系；有活动版本时仍返回 409，只有已删除版本不阻止删除项目。重复访问已删除对象按不存在处理，不能用 ADMIN 例外读取已删除业务对象。

软删版本释放一个活动版本名额。项目软删后仍计入用量，直到文件清理完成并删除项目根记录才释放名额。新的创建使用新的 ID，安装身份及项目绑定保持不变。尚未永久清理的已删除资源，其原创建键重放返回 409 / `PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT`，不复活资源，也不重新消耗容量；父项目随后删除仍保留该回执冲突语义。

列表、分页总量、直接 ID、成员、上传、修订、页面树和新预览授权均排除已删除对象与已删除父项目。删除在同一事务中清除内部预览会话，并永久撤销、停用其保留的公开分享；新公开信息/密码校验以及删除前发出的分享 HTML、资源和页面树请求均返回不可用（404）。删除前签发的内部 runtime 后续请求维持 403。引用保留仅保护数据，不授予继续访问；已下载的内容无法远程收回。

已删除项目和版本从各自 `deletedTime` 起保留 **30 × 24 小时**。到期条件为 `deletedTime <= 服务端当前时间 - 30 天`；到期即从回收站计数和分页中排除，恢复返回 404，即使后台尚未物理清理或文件仍存在，也不能恢复。保留期固定，不提供手工永久删除或单修订删除接口。后台在原数据库锁内重新检查删除状态和期限，删除到期版本、全部修订、分享、会话及关联创建回执，并在同一事务登记文件清理；父项目仅在子版本全部清理后清理成员等关联，待文件清理任务全部结束才删除项目根记录，不提前级联删除较新的子版本。文件由原有有界队列异步重试删除，I/O 失败或重启可能延迟磁盘回收，不能将 30 天理解为文件在到期瞬间已消失。历史不明来源任务继续隔离。文件和数据库需同窗口联合备份，详见[数据说明](DATA.md#不可变修订与旧内容迁移)。

## 回收站与逐项恢复

| 请求 | 授权与行为 |
| --- | --- |
| `POST /prototype-hub/projects/_deleted/_query` | 项目 `query` 动作；只查询当前 owner 或有效 ADMIN 可恢复的已删除项目，editor/viewer 不返回该项目 |
| `POST /prototype-hub/versions/_deleted/_query?projectId=…` | 版本 `query` 动作；父项目须活动且当前账号有编辑能力，owner/editor/admin 可查询，viewer 不可查询 |
| `POST /prototype-hub/projects/{id}/_restore` | 项目 `save` 动作与当前 owner/admin；只恢复父项目，返回同一 ID 的项目响应，已删除子版本仍留在回收站 |
| `POST /prototype-hub/versions/{id}/_restore` | 版本 `save` 动作与活动父项目的编辑能力；只恢复指定逻辑版本，返回同一 ID 的版本响应 |

两种回收站查询复用上方分页 DTO、大小限制、名称字面匹配及稳定排序；授权、删除状态与未满 30 天的期限在数据库 COUNT 和分页前生效，不接受客户端 `includeDeleted` 来扩大普通查询。响应增加 `deletedTime`，活动对象为 null，已删除对象为删除时的 Unix 毫秒；不增加客户端可改写的到期字段。

恢复时重验当前身份与项目角色。恢复原项目不新增占用。恢复版本须重验父项目状态与当前版本容量，和新建版本使用相同数据库锁，多副本争抢最后一个名额只有一次成功。版本容量不足返回 409。对象已经活动返回 409 / `PROTOTYPE_HUB_RESOURCE_ACTIVE`；不存在、保留期已满或父项目仍删除返回 404。权限不足沿用项目范围的 403/404 规则，失败不会清空删除标记、改变引用或占用额度。

恢复保留原项目/版本 ID、成员谱系、当前修订指针、全部修订和创建回执，不新增回执。恢复后同一原创建键仍须通过当前权限和指纹校验，成功只重放同一 ID 与原成功快照，不额外占用名额。删除记录尚未永久清理时旧键仍冲突；资源及关联回执永久清理后，该键不再提供去重保证，相同键的新请求仍须通过当前权限和容量校验，可能创建新 ID，不会复活旧 ID。恢复父项目不会复活其子版本、旧内部预览或已经撤销的分享。恢复后需重新打开内部预览或新建分享；旧公开链接、旧密码授权及旧运行文件凭据继续拒绝。

## 修订页面深链

平台内预览路由为 `/preview/{projectId}/{versionId}?revisionId={rid}&pageId={pageId}`。未指定修订的旧链接只在进入时解析一次当前修订，随后将实际修订和选中页面写入地址；刷新会重新校验当前身份并换取该固定修订的短期凭证，后续上传不会让链接悄悄切到新内容。浏览器前进、后退只切换同一已授权修订内的页面，切换修订则重新鉴权。显式错误、重复或不存在的定位参数不可自动退回当前修订或首页。

`pageId` 必须精确匹配本次授权修订页面树中的唯一页面，运行路径取自该节点，不接受地址栏传入任意文件路径；目录不能作为页面目标。页面名称和路径查找只在已授权树内进行，不扩大数据范围。页面树中没有稳定标识的旧节点可以展示，但不能生成声称固定页面的链接。页面身份始终是 `(revisionId,pageId)`，不能仅凭相同路径跨修订定位。

公开预览路由为 `/share/{token}?revisionId={rid}&pageId={pageId}`，仍按原分享策略重新获取授权；查询参数不授予历史修订访问权。`latest` 分享发布 R2 后，原来固定 R1 的页面深链重新打开时会显示目标已变化或不可用，不能自动展示 R2，也不能据此重新获取 R1 的授权；原先已经签发的 R1 凭据仍按分享生命周期规则校验。需要长期固定 R1 的公开链接时，应使用绑定 R1 的 `fixed` 分享。分享密码、派生访问密钥、短期内部凭证和平台登录令牌均不写入深链或复制结果。

无成员范围的内部定位请求返回 404，项目内角色或通用动作不足维持原 403；已签内部运行凭证到期、撤权也维持原 403。公开分享过期、暂停、撤销或删除后返回原有不可用错误，深链不能绕过这些校验。错误时清除旧预览，不继续显示上一次目标。

## 分享生命周期

管理接口沿用 `prototype-hub-share` 的 `query/save/delete` 动作，并与项目的分享管理范围取交集；owner、editor 和有效 ADMIN 例外可管理，viewer 不能借通用 save 权限获得分享管理能力。管理响应增加 `revisionMode/revisionId/revoked/configVersion`，不返回派生密钥、密码散列或密码明文。公开信息中的 `revisionId` 始终为本次实际授权的修订。

| 请求 | 参数与行为 |
| --- | --- |
| `POST /prototype-hub/versions/{id}/shares` | 原 `password/expiresAt/description` 保留；可选 `revisionMode`，默认 `fixed`。fixed 可指定该逻辑版本下的历史 `revisionId`，省略则绑定锁内当前修订；latest 禁止传修订 ID。 |
| `PUT /prototype-hub/shares/{id}` | 完整配置替换：`expectedVersion/description/expiresAt/revisionMode/revisionId/passwordAction/password`。description、expiresAt 为 null 时清空；不改变启停状态。 |
| `PUT /prototype-hub/shares/{id}/enabled` | `{"expectedVersion":1,"enabled":false}` 暂停；true 重新启用。 |
| `POST /prototype-hub/shares/{id}/rotate-link` | `{"expectedVersion":1}` 原子轮换链接 token 与访问密钥，记录 ID 和内容策略保持不变。 |
| `POST /prototype-hub/shares/{id}/revoke` | `{"expectedVersion":1}` 永久撤销，保留管理记录；撤销后不能编辑、启用或轮换。 |
| `DELETE /prototype-hub/shares/{id}` | 保留原有物理删除语义及 delete 权限，不要求 expectedVersion。 |

`passwordAction` 必填并使用 `keep/replace/remove`：keep 保留密码，replace 必须同时提供新密码，remove 去除密码；新密码遵守 BCrypt 的 UTF-8 72 字节上限。普通 fixed → fixed 编辑省略 revisionId 时保留已有修订，不因上传新包而移动；latest → fixed 必须明确选择修订。配置中的有效期为 Unix 毫秒，新的非空有效期必须在未来。

新记录的 `configVersion=1`；每次成功编辑、启停、撤销或轮换递增，客户端提交最近读到的 expectedVersion。并发或过期版本返回 409，需刷新记录后由用户确认重试，不能自动覆盖。所有这些管理变更都会轮换内部派生密钥，暂停后重新启用也不会复活旧的 HTML、资源或页面树凭据；轮换链接另外使旧 token 不再可用。

`fixed` 在打开时读取指定修订，`latest` 在公开信息/密码校验时解析一次当前修订。两者均返回明确包含修订的 `runtimeBaseUrl/previewUrl/pagesUrl`，客户端应使用返回 URL，不能自行拼接当前修订。一次授权后的页面树、HTML 与相对资源保持该快照，即使期间上传新修订；每次资源读取仍检查最新分享启停、有效期、撤销状态及密钥。修改密码后，正在完成的旧密码校验也不能取得新配置的密钥。受密码保护的信息在校验前不包含运行或页面树访问凭据；公开客户端不发送平台登录 token。

新规范路径为 `/prototype-hub/public/shares/{token}/{derivedKey}/revisions/{rid}/runtime/**` 和同级 `/pages`。已发布的无 rid 分享资源路径仅作为固定分享兼容入口，接受原有效访问密钥或当前固定修订的派生密钥，均固定到持久化的修订；跟随模式不接受该入口。既有空 revisionId 分享仍须显式旧内容迁移，不能退回读取当前版本。已发给浏览器的内容无法远程收回，外围代理与日志也须避免记录完整凭据。

## 分享邮箱身份

访问者身份由分享管理员逐条开启，默认关闭，不影响免账号预览。默认使用邮箱OTP；管理员还可单独允许只填姓名的低保障身份，界面明确标为“未验证”。两种身份都不创建平台用户，姓名/公司均为自述，邮箱验证也不代表实名或公司认证。固定分享支持手动复制定向邀请，仍需指定邮箱重新OTP；开启页面反馈后可进行文字反馈与网页回复，不含人工身份关联或业务邮件提醒。

`GET /prototype-hub/shares/{id}/review` 返回 `{enabled,allowUnverified,allowComment,mailAvailable,configVersion}`，需要分享query及项目SHARE范围；`PUT` 同路径接受 `{enabled,allowUnverified?,allowComment?,expectedVersion}`，需要分享save及同一范围。两个许可的旧空值均按false，旧客户端省略或传null时保留已有设置，不因普通分享编辑或SMTP故障而开启。低保障入口要求身份总开关与该许可同时启用。页面反馈还要求有效固定分享及修订；enabled=false同时显式allowComment=true返回400，关闭身份时新界面同时提交allowComment=false。旧客户端关闭身份可保留存储标志，但返回的有效allowComment为false。策略更新沿现有CAS并轮换分享凭据，旧预览和身份失效，重新开启不恢复旧会话；409后须刷新并重新确认。已通过密码授权的公开分享提供 `reviewEnabled/reviewAvailable/reviewUnverifiedAllowed`；最后一项仅在分享授权、身份总开关和低保障许可同时有效时为true，身份context也返回两个许可的有效值。

公开入口相对于 `/prototype-hub/public/shares/{token}/review`，均为JSON POST，始终提交当前分享证明 `{revisionId,accessKey}`。固定与跟随模式都绑定本次明确修订，不隐式切换current。所有请求要求精确受信Origin，拒绝缺失、null及其他站点；代理配置见[运维说明](OPERATIONS.md#邮箱身份与smtp)。

| 子路径 | 额外字段 | `result` |
| --- | --- | --- |
| `/context` | 无 | `{revisionId,enabled,allowUnverified,allowComment,mailAvailable,csrfToken,session}`，匿名session为null |
| `/challenges` | `email,displayName,company?,invitationToken?` | `{challengeId,expiresAt,resendAfter}`，不返回验证码或邮箱 |
| `/verify` | `challengeId,code` | 同context，成功session非空，轮换Cookie与CSRF |
| `/unverified` | `displayName,company?`，不收集邮箱 | 同context，明确返回未验证身份；仅显式允许时可用，不发送邮件 |
| `/logout` | 无 | `{loggedOut:true}`，仅撤销当前身份并轮换匿名Cookie |

context设置 `prototype-review` Cookie：HttpOnly、默认Secure、SameSite=Strict、无Domain、最长八小时，Path固定为 `/api/prototype-hub/public/shares/{token}/review`。其余四项同时要求Cookie与context返回的 `X-Review-CSRF`。退出后重取context；Cookie/CSRF不进入原型iframe、URL、postMessage或本地持久存储。只有专用review客户端使用同源Cookie，其他公开预览客户端仍省略凭据。

身份仅含 `{guestId,displayName,company,maskedEmail,verificationLevel,expiresAt}`。`verificationLevel`为 `email` 或 `unverified`；邮箱身份返回脱敏邮箱，未验证身份的 `maskedEmail`为null。姓名trim后非空且最多100字符，公司可空且最多200字符；姓名和公司拒绝Unicode控制字符，不以trim吞掉非法字符。邮箱OTP请求中的邮箱trim并整段按不区分大小写规范化，最多254字符。同项目同邮箱跨设备重新OTP恢复相同guestId，其他项目独立；恢复仍需当前分享和密码证明，不按姓名合并。

未验证身份使用服务端随机ID，与已验证联系人隔离。八小时从首次签发起固定计算；对同一有效未验证会话重复提交只返回原身份及原到期时间，不改姓名/公司、不续期。有效邮箱身份调用 `/unverified` 返回409 / `PROTOTYPE_HUB_REVIEW_IDENTITY_EXISTS`，需先显式退出。会话丢失、退出、到期或被撤销后，不能按姓名、公司、邮箱或OTP找回该未验证身份；重新申请得到另一身份。后续邮箱验证也不自动合并历史未验证身份。分享配置换代等使旧会话失效后，持有新分享证明的访客可再次明确申请新的随机身份，即使浏览器仍带旧Cookie；这不会找回旧ID或延长旧身份。未知会话等级仍被拒绝。当前没有人工恢复或关联入口，需联系项目管理员线下处理。

验证码六位ASCII数字、五分钟有效、最多五次错误、一次使用；错误尝试持久提交，并发正确验证仅一次成功。同项目同邮箱重发使旧码失效。每项目每小时最多60封，项目内每邮箱5封并冷却60秒，数据库保证跨副本一致；SMTP失败也占发送限额。pending、失败或取消发送不能验证，不自动重试不确定发送或降低验证等级。

新建未验证身份使用独立的数据库限频域：每项目每小时60次、当前Cookie每小时5次且冷却60秒；不占用或退还OTP发送窗口。同一有效会话的原样返回不计新建。Cookie限频不等同实名或设备识别，清除Cookie不能绕过项目总量上限。SMTP未配置或发送失败时，仍须由管理员显式允许、由访客主动选择此入口，不自动降级。

未知、错误、过期、已用或不匹配的challenge统一400 / `PROTOTYPE_HUB_REVIEW_CODE_INVALID`。非法输入400，分享证明/Origin/CSRF不符或未允许低保障身份403，分享不可用404，配置或身份状态冲突409，限频429；SMTP未配置或失败只使邮箱发码返回503。分享修改、停用、撤销、到期或软删均逐请求阻断旧身份，重新启用不复活旧授权；邮箱身份到期需重新OTP，未验证身份到期不能恢复原ID。

### 固定分享邀请

邀请只确认指定邮箱在同一固定分享下的身份，不将分享变为“仅受邀者访问”，不改变普通邮箱OTP或管理员已允许的未验证入口。邀请链接不代替分享密码或访问证明，不是免验证登录链接，也不会自动发送邀请邮件。

管理接口基于 `/prototype-hub/shares/{shareId}/review-invitations`，查询要求 `prototype-hub-share.query`，创建/撤销要求 `prototype-hub-share.save`；各项均同时检查当前项目SHARE能力。

| 请求 | 输入/结果 |
| --- | --- |
| `POST` 基础路径 | `{email,expectedShareVersion}`；返回 `{invitation,invitationToken}`，原始邀请凭据仅本次响应提供 |
| `POST /_query` | `{pageIndex:0,pageSize:20}`；返回标准服务端分页，记录不含原始凭据或完整邮箱 |
| `PUT /{invitationId}/revoke` | `{expectedVersion}`；返回当前邀请记录，不能撤回已成功签发的访客会话 |

`invitation` 为 `{id,maskedEmail,status,configVersion,createdAt,expiresAt,consumedAt}`，时间使用Unix毫秒，未消费的consumedAt为null。状态为 `pending/consumed/revoked/expired/invalidated`；列表根据当前分享绑定与访客状态判定，不仅依赖存储的撤销标记。页码0–10000、每页1–100，按创建时间降序、ID升序；越界页保留total并返回空data，不接收任意查询表达式。

只允许活动、已开启访问者身份且已绑定有效修订的 `fixed` 分享创建邀请；`latest` 须先显式改为固定修订。创建提交刚读取的分享配置版本，陈旧版本返回409；邀请有效期为创建后24小时与分享有效期的较早者，后续上传不会移动邀请目标。创建使用独立数据库限频：每项目每小时60次、项目内每收件邮箱5次并冷却60秒，不占用或退还OTP发送窗口。

撤销前先校验邀请的expectedVersion；同版本已撤销记录可原样返回，pending变更为revoked并增加版本。已消费、到期或失效记录返回409，不能重新启用。分享配置换代、暂停、撤销、到期、关闭身份或资源回收使旧待用邀请失效；邮箱访客停用及重新启用后的状态版本也必须匹配，不能让旧邀请复活。撤销邀请不撤销已建立的身份，需要时另用访问者管理停用该访客。

管理员从现有同源分享地址生成 `#reviewInvitation=TOKEN` 链接并明确复制，关闭弹窗或切换分享即清空原始凭据。公开外壳先捕获并清除片段，仅在当前同一分享的内存中保留；它不进入查询字符串、原型URL、postMessage、本地存储或日志。访客自己输入指定收件邮箱，不提供公开邀请详情或邮箱回显。即使已有身份，也须先明确退出并完成本次新的邮箱OTP；退出不自动放弃同页待用邀请。

带邀请的challenge在准备、SMTP受理确认和验证消费时重验邮箱、固定修订、分享配置/密钥代次及访客状态版本。invitationToken非null时必须为43位URL安全字符，格式非法返回400；格式合法但未知、已用、撤销、到期或收件人/范围不匹配的邀请统一返回403 / `PROTOTYPE_HUB_REVIEW_INVITATION_INVALID`，不静默回退普通发码。verify仍只提交原有 `{revisionId,accessKey,challengeId,code}`，邀请关联从challenge读取，不能另传替换邀请。正确OTP在同一事务消费邀请与challenge并建立邮箱身份/会话，并发只能成功一次；错误验证码提交尝试次数但不消费邀请。SMTP仍只发必要验证码，失败不自动重试或降低身份等级。用户可明确放弃邀请后独立使用普通身份入口，不自动关联未验证身份。

### 项目访问者管理

项目详情按邮箱已验证与未验证身份分别分页，不创建平台用户或新的全局菜单。以下接口分别要求 `prototype-hub-share:query/save`，并同时检查当前项目的 SHARE 能力；项目所有者、编辑者和有效管理员按现有能力操作，只读成员不能查询或修改。跨项目或跨身份等级替换guestId返回404；已到期未验证身份的状态更新也返回404，不能仅凭访客ID访问。

| 请求 | 输入/结果 |
| --- | --- |
| `POST /prototype-hub/projects/{projectId}/review-guests/_query` | `{verificationLevel:'email',pageIndex:0,pageSize:20}`；等级可为 `unverified`，省略时查email；返回标准分页，含真实total和data |
| `PUT /prototype-hub/projects/{projectId}/review-guests/{guestId}/enabled?verificationLevel=unverified` | `{enabled,expectedVersion}`；查询参数省略时操作email身份，返回当前状态 |

等级仅接受精确的 `email`、`unverified`，无效值返回400，不能回退为邮箱查询或合并两类数据；状态更新的查询参数只允许单个值，显式空值或重复参数也返回400。页码0–10000，每页1–100；按更新时间降序、ID升序排序。越界页保留真实total并返回空data，不回退最后一页；不接收任意查询表达式。列表与修改结果仅含 `{id,displayName,company,maskedEmail,verificationLevel,enabled,configVersion,createTime,modifyTime,expiresAt}`，不提供完整邮箱、会话或验证码摘要；邮箱身份expiresAt为null，未验证身份返回固定到期时间及null maskedEmail。

旧邮箱行的enabled空值视为true、configVersion空值视为0。修改必须提交刚读取的版本；陈旧版本返回409，刷新后由操作者重新确认，不自动重试。相同版本和相同状态无副作用；实际转换才增加版本和修改时间，并在项目锁事务中移除对应身份会话，邮箱身份还撤销该项目规范邮箱的验证码。未验证身份没有邮箱验证码，操作它不会修改同名邮箱联系人。

停用后已打开设备的context返回session:null，匿名原型预览仍依分享自身策略。重新启用不会恢复任何旧Cookie、旧验证码或到期时间：邮箱身份必须重新OTP且保留原guestId；未验证身份无法重新证明原身份，新建也不会找回旧ID。发送中的邮件可能已被SMTP受理，但状态切换阻止该旧验证码用于验证，平台不能撤回已投递邮件。管理状态变更不退还发送或身份创建限额，不改变其他身份或项目的数据。

## 人工核实后的历史评审授权

项目 owner 或当前有效 ADMIN 可在核实线下依据后，将一个旧未验证访客在**同一分享、逻辑版本及固定修订**中的历史公开线程授权给本项目已有且启用的邮箱访客。此操作不合并身份、不修改历史作者、原消息或草稿，也不恢复旧未验证会话。来源以已有线程为准，来源访客行已到期清理仍可处理；不能按姓名或公司自动匹配。

接口基于 `/prototype-hub/projects/{projectId}/review-associations`。查询要求 `prototype-hub-project.query`，创建及撤销要求 `prototype-hub-project.save`，同时要求当前项目 MEMBERS 能力（owner/有效 ADMIN）；editor/viewer 无此能力。

| 请求 | 输入 | 结果 |
| --- | --- | --- |
| `POST /_detail` | `{sourceThreadId}` | 来源线程、版本/分享/固定修订、当前分享版本、eligible/unavailableReason、当前未撤销关联 |
| `POST /_query` | `{sourceThreadId,pageIndex,pageSize}` | 同来源完整固定范围的授权审计分页，包含已撤销及失效记录 |
| `POST /` | `{sourceThreadId,targetGuestId,expectedShareVersion,expectedTargetVersion,evidenceReference,clientRequestId}` | 新授权；目标只能选已有启用邮箱访客，核实依据为必填纯文本（最多1000字符） |
| `PUT /{associationId}/revoke` | `{expectedVersion,reason,clientRequestId}` | CAS撤销及当前审计状态；reason必填且最多1000字符 |

记录状态为 `active`、`invalidated` 或 `revoked`，包含创建/撤销操作人、时间、依据/原因及独立 configVersion；不返回分享密钥、代次摘要或来源私有身份ID。未撤销的同来源固定范围只能有一个授权，失效记录仍占此槽，必须显式撤销后重新核实创建。分享配置/密钥代次变化或目标停用再启用均使旧授权失效，新的有效邮箱会话不能使其复活。

创建/撤销复用操作人和完整语义隔离的 clientRequestId：同键同内容返回当前状态，不重复授权或审计变更；改内容返回409。旧创建键在撤销后重放仍返回 revoked，不能恢复授权；陈旧分享、目标或授权版本，以及重复未撤销授权返回409。结果不明确时保留原键，刷新当前状态后由用户明确重试。

目标仍须用自己的有效邮箱评审会话及当前相同分享证明访问。公开线程列表/总览的 COUNT、分页和详情在数据库中应用“本人或当前有效授权”范围，消息和图片继续只读 public；新建线程、消息作者、限频和回执始终使用实际邮箱访客。公开 Thread 额外返回 `accessMode:'own'|'associated'` 与 `canReopen`；只有本人且 resolved 时 canReopen 为 true，管理端省略这两个新增字段。关联访客可以公开文字/图片回复，回复 resolved 线程沿原规则自动重开，但不能调用显式状态接口。撤销后未来读取、图片、写入及旧回执重放重新校验并拒绝；已传回客户端的字节不能收回。

## 固定页面文字反馈

反馈绑定平台外壳选中的固定修订与唯一manifest页面，不跟随iframe内部导航。仅启用身份和allowComment的有效fixed分享可用；旧页面没有唯一pageId、页面不在清单或分享跟随最新时不提供反馈入口。服务端按清单校验pageId并生成pageName/pagePath，不接受客户端提供作者或页面路径作为授权依据。当前支持文字线程、网页双向回复、内部备注、解决/重开、成员专用线程负责人、访客创建时的根页面点/矩形/椭圆位置快照，包内注入frame的显式DOM元素位置，以及访客初始投稿和已有线程回复中的单张手动图片；不推断元素业务语义，不含通用附件、全局分派队列、消息编辑删除或业务通知。

公开接口基于 `/prototype-hub/public/shares/{token}/review`，所有请求均要求受信Origin、当前HttpOnly Cookie、`X-Review-CSRF`，返回no-store；除跨页总览外均提交 `{revisionId,accessKey,pageId}`：

| 请求 | 额外输入 | 结果 |
| --- | --- | --- |
| `POST /threads/_query` | `{pageIndex,pageSize,state?}` | 本人或当前有效人工授权线程的PagerResult |
| `POST /threads/_overview` | `{revisionId,accessKey,pageIndex,pageSize,state?}`，不需pageId | 当前固定修订中本人或当前有效人工授权跨页线程的PagerResult |
| `POST /threads/{threadId}/_detail` | 无 | 当前本人或有效人工授权范围内的单个Thread，不受列表分页或state筛选影响 |
| `POST /threads` | `{text,clientRequestId,anchor?,elementTarget?}` | Thread，含初始公开消息的原子创建结果 |
| `POST /threads/_with-image` | multipart中的request含`{text,clientRequestId,anchor?,elementTarget?}`及上述页面字段，另含image | Thread，首条公开消息附单张图片 |
| `POST /threads/{threadId}/messages/_query` | `{pageIndex,pageSize}` | 仅公开消息的PagerResult |
| `POST /threads/{threadId}/messages` | `{text,clientRequestId}` | Message，作者始终来自当前访客会话 |
| `PUT /threads/{threadId}/status` | `{state:'open',expectedVersion,clientRequestId}` | Thread，访客只能重开 |

逐页接口的本人范围同时匹配项目、逻辑版本、分享、固定修订、页面、保障等级命名空间和guestId；跨页总览仅省略页面条件；邮箱访客另可按上述显式人工授权读取同分享固定修订的来源历史公开线程，没有有效授权的其他客户、其他分享或另一保障等级仍不可读。同项目邮箱重新OTP可找回同一身份，但仍须当前相同分享授权；新分享不继承原分享线程，未验证身份丢失或到期后不能按姓名/邮箱恢复。分享或访客停用、身份过期、禁反馈后，公开读取与写入均失效，不删除已有反馈。

管理接口基于 `/prototype-hub/versions/{versionId}/review-threads`，查询要求版本query，写入要求版本save，且始终同时要求当前项目EDIT。仅有项目READ的查看者不能读取客户反馈或内部备注：

| 请求 | 输入 | 结果 |
| --- | --- | --- |
| `POST /_query` | `{revisionId,pageId,pageIndex,pageSize,state?}` | Thread的PagerResult |
| `POST /_overview` | `{revisionId,pageIndex,pageSize,state?,assignment?}`，不需pageId | 当前固定修订全部页面的Thread分页；assignment仅成员入口支持 |
| `POST /{threadId}/_detail` | `{revisionId,pageId}` | 当前管理范围内的单个Thread，不受列表分页或state筛选影响 |
| `POST /{threadId}/messages/_query` | `{revisionId,pageId,pageIndex,pageSize}` | 含内部备注的Message分页 |
| `POST /{threadId}/messages` | `{revisionId,pageId,text,visibility:'public'|'internal',clientRequestId}` | Message，成员作者从当前登录身份获取 |
| `PUT /{threadId}/status` | `{revisionId,pageId,state:'open'|'resolved',expectedVersion,clientRequestId}` | Thread |

管理端不新建客户顶层线程。分享或访客停用后，有权成员仍可处理归档反馈；项目、版本或修订本身不可用时继续拒绝。线程为 `{id,revisionId,pageId,pageName,pagePath,summary,authorName,authorCompany,verificationLevel,state,configVersion,createdAt,updatedAt,anchor,elementTarget}`，summary取初始公开文本前200个Java字符，作者资料与保障等级为首次投稿快照。消息为 `{id,threadId,text,authorType,authorName,authorCompany,verificationLevel,visibility,createdAt,image}`；authorType为guest/member，成员verificationLevel为null。响应不返回作者ID、完整邮箱或凭据。

跨页总览使用独立请求，不放宽原逐页请求的pageId要求。revisionId必填，公开端还必填accessKey；pageIndex为0–10000、默认0，pageSize为1–100、默认20，state可省略或为精确的open/resolved，空字符串无效。服务端在固定项目、版本和修订范围内先过滤再真实COUNT、分页，按公开updatedAt降序、ID升序；越界页返回空data并保留真实total，不回退末页。公开总览仍同时限定当前shareId、guestId及保障等级，不因跨页而跨分享或合并身份；成员总览仍要求版本query与当前项目EDIT。两端返回相同Thread投影和已有不可变页面快照，不附带消息、内部备注数量或负责人；内部备注与分派不改变公开时间、状态版本或排序。

仅成员总览支持可选assignment：精确字符串mine表示分派给当前登录账号，unassigned表示assignee_id为NULL，省略或null表示全部；空字符串、all及其他值无效。当前账号由服务端解析，不接受客户端指定actor或assignee ID。责任筛选与state按AND组合，COUNT和分页使用相同条件，旧客户端省略筛选保持原结果。停用或撤员等不可用负责人仍属已分派，须通过原授权入口明确清除，不自动归入未分派；账号删除仍沿原同步清除规则处理。被分派本身不授予权限，公开总览保持原请求DTO、解码行为和本人范围，不支持成员责任筛选或返回内部分派数据。

成员界面提供“全部负责人／分派给我／未分派”，修改任一筛选重置到第一页，清除同时重置状态和责任筛选；手动刷新或重试保留当前组合。范围、修订或实际账号变化重置筛选并取消旧请求，迟到结果不能覆盖新范围。分派或清除仍在原线程入口完成，返回总览后须明确刷新才能反映当前分派；不轮询、不自动转交或新增通知。

总览只读，不自动加载每条消息或全部分页。外壳明确选择一行后，先核对其修订、线程及已加载manifest中唯一非目录页面，再导航到原revisionId/pageId/threadId目标并由详情接口重新授权；URL不携带凭据或正文。打开、关闭总览及返回同一线程不清空原文字、File、锚点、请求键或分派意图。跨目标时若有草稿、未知结果或正在编辑的分派，须明确确认放弃；取消保持原payload、请求键和地址，不能把未知请求自动重投。

anchor仅可在访客创建线程时提交，省略或null表示无位置；旧线程返回null，回复与状态请求不接受锚点修改。非空结构为 `{space:'root-document-css-px-v1',shape:'point'|'rect'|'ellipse',x,y,width,height,documentWidth,documentHeight,viewportWidth,viewportHeight}`。八个数值均为JSON整数CSS像素，不接受数值字符串或小数；文档宽高为1–1000000，视口宽高为1–16384。x/y及width/height均非负，坐标及右/下边界不得超出文档；point的width/height均为0，rect/ellipse的宽高至少1。只保存和返回上述类型化字段，不接受选择器、frame路径、HTML或任意上下文。

根文档几何是用户提供的静态显示快照，不构成页面身份、DOM真实性或访问权限证明。线程归属仍由当前授权与manifest固定页面决定。外壳只在用户明确操作时向当前sandbox根文档发送几何；原型不接收线程/页面/修订标识、正文、作者、图片或凭据。根文档路径必须精确匹配外壳从已验证运行地址提取的encoded相对路径，且不含query/hash；不匹配时不可采集或定位。该几何通道检查防止正常内部导航误绑，不证明恶意原型脚本的可信性，不扩展到子frame。

定位必须同时精确匹配记录的文档及视口宽高，不匹配时隐藏标记并明确不可定位，不缩放、拉伸、重锚或修改所选页面。匹配时可滚动到位置；后续尺寸变化使标记失效。同尺寸动态内容仍可能改变，因此位置不表示持续跟踪某个元素。捕获和定位均不会自动投稿，锚点与线程及首消息同事务保存，创建后不可修改或迁移到其他修订。

`elementTarget` 与非空 `anchor` 互斥，只能在访客初建文字或附图线程时提交；省略/null保持旧行为和原幂等指纹，旧线程返回null。它严格包含 `{space:'frame-element-v1',frames,elementId,tagName,textHint,viewportWidth,viewportHeight}`，未知/缺少字段与类型转换均拒绝。`frames` 为0至4层数组，每层严格为 `{elementId,resourcePath}`；空数组表示根文档。元素及frame的 `elementId` 匹配 `[A-Za-z][A-Za-z0-9_.:-]{0,127}`，`tagName` 匹配小写 `[a-z][a-z0-9]{0,31}`，`textHint` 最多160个UTF-16单位且无C0控制符或未配对代理字符，保存捕获时的普通文本提示，不解释HTML。终端文档视口宽高必须为1至16384的JSON整数。

frame的 `resourcePath` 为最长4096的非空ASCII encoded相对POSIX路径，不含query/hash、反斜杠、原始空白或控制字符；首段不得包含冒号，不接受空、`.`、`..` 段。百分号转义必须完整且为有效UTF-8；逐段解码不得产生`.`、`..`、斜杠、反斜杠或C0/DEL。编码空格可作为文件名的一部分。它只描述当前运行基址内的包内子文档，不是URL或文件读取指令，服务端不会抓取该路径。

元素定位是用户显式选择的DOM位置，不构成设计源、业务语义或可信身份。运行时只接受当前根文档通道；逐层以直属frame窗口、当前相对路径和有界握手定位，末层要求唯一可见的id、tag、文本提示及视口尺寸完全相符。隐藏、删除、重复id、提示变化、frame导航、query/hash、未注入或外部frame均明确不可定位，不猜测元素，不自动改成几何或迁移修订。进入frame必须由用户明确选择；不支持的子frame可由用户另外选取其外层元素。清除、切模式/范围/身份及代次变化退役全部子通道，迟到事件不能恢复旧位置。`PROTOTYPE_REVIEW_ELEMENT_COMMAND` / `PROTOTYPE_REVIEW_ELEMENT_EVENT` 与既有几何/Inspect通道独立；仅传位置元数据，不传身份、线程标识、正文、图片、完整运行基址或凭据，也不增加 `allow-same-origin`。F27人工说明仍仅使用原根文档几何。

访客创建附图线程使用 `POST /threads/_with-image`；已有线程仍可在公开和管理端的各自base下调用 `POST /{threadId}/messages-with-image`。以上接口均使用multipart/form-data且只含两个part：`request`必须为application/json，内容为该端原文字创建或回复请求；`image`为唯一文件。拒绝重复、多余part及多个文件，正文仍必填，原纯文字JSON端点保持兼容。附图创建仅对访客开放，线程、首条public消息、thread.created事件及回执同事务落库；返回原Thread投影，不增加image字段，成功后通过原消息分页与图片读取接口查看首图。图片只支持实际可解码的PNG/JPEG，原始字节最多5 MiB，宽高均为1–16384且像素总数不超过16000000；服务端检查签名、真实格式和尺寸，客户端MIME、扩展名与文件名均不作为格式或路径依据。原文件名不保存或展示，保存验证后的原始字节，不承诺重编码、去除EXIF或自动截图。

消息新增 `image:null|{contentType,size,width,height}`；contentType为image/png或image/jpeg，size为原始字节数，宽高为真实像素。旧文字消息为null，不返回文件路径、文件名、URL、内容摘要或额外身份信息。图片继承所属消息的public/internal可见性，内部图片不进入公开消息列表、计数或时间投影。每条消息最多一张，不支持追加、替换、单图删除或无正文投稿。

读取用 `POST /{threadId}/messages/{messageId}/image`，JSON为该端原ReviewPageRequest：管理端含revisionId/pageId，公开端再含accessKey。每次读取重验当前项目/分享/身份、固定修订页面以及message→thread关联；公开端只能读取本人或当前有效人工授权线程的公开图片。返回真实image/png或image/jpeg字节，带nosniff、private/no-store及固定安全inline文件名image.png或image.jpg；缺失或损坏时明确失败，不回退其他消息或最新修订。没有公开GET、静态资源路径或永久签名链接，分享密码、身份失效和项目撤权同样阻断未来读取；已交付到客户端的字节不能撤回。

附图创建与纯文字创建共享原clientRequestId的创建操作范围。省略或null的anchor保持原文字指纹；非空anchor按固定字段顺序加入指纹；非空elementTarget以固定顺序及长度前缀的深快照加入指纹，附图再追加真实图片SHA-256。同键同文字、位置元数据及图片字节返回原线程，不重复线程、首消息、事件或限频。同键改文字、位置元数据、图片或在无位置/有位置、几何/元素、文字/图片间切换返回原409幂等冲突。图片回复仍沿用各自原回复操作范围，同键同文字、可见性及图片字节重放原消息。原文字指纹和已有回执保持兼容；成功写入只保留实际首消息或回复所引用的图片，重放清理本次未引用的上传候选。未知结果保留同一File和请求键，由用户明确重试；改变内容才代表新意图。文件落盘与数据库不伪称跨资源原子事务：线程、消息、事件和回执同事务，明确回滚/未进入事务时补偿候选文件，UNKNOWN保留潜在已提交内容；进程崩溃遗留的未引用候选由停写后的完整v3离线审计处理。

图片错误为400 / `PROTOTYPE_HUB_REVIEW_IMAGE_INVALID`（实际格式、解码或维度）、400 / `PROTOTYPE_HUB_REVIEW_IMAGE_TOO_LARGE`（原图字节预算）、400 / `PROTOTYPE_HUB_REVIEW_IMAGE_PARTS_INVALID`（part、JSON、校验及multipart解析预算）和404 / `PROTOTYPE_HUB_REVIEW_IMAGE_UNAVAILABLE`（无图、缺文件或完整性失败）。解析期超限可能先返回PARTS_INVALID，原Origin、CSRF、会话、权限及409幂等冲突码保持。

线程详情沿用上述页面与当前身份校验，不从threadId反推或授权另一页面。缺失、没有当前本人/有效人工授权、其他分享或不匹配项目、版本、修订、页面的线程统一返回404 / `PROTOTYPE_HUB_REVIEW_THREAD_UNAVAILABLE`；分享策略、会话和页面自身失效仍返回各自既有错误。详情只返回同一Thread投影，不附带内部消息数量或时间，不修改状态、限频、回执或领域事件。消息仍通过原分页接口读取。

成员预览和公开分享可在原页面深链中加入 `threadId`：`?revisionId={rid}&pageId={pageId}&threadId={threadId}`。threadId为43位URL安全随机标识；线程目标必须是三个单值、非空、格式有效的完整标识，重复、非法或不完整目标显示错误，不自动打开首页、另一线程或新建投稿。URL仅定位，仍须完成当前项目授权或分享密码、访客身份及待用邀请流程；完成后继续定位，不自动发码、退出身份、放弃邀请或提交文字。未验证身份丢失后，链接不能恢复原身份。

指定线程通过详情接口独立读取，允许不在当前列表页或筛选结果中；不扫描全部列表、不插入伪列表行或修改total。复制当前线程链接只保留当前成员预览或公开分享外壳路径和上述三个标识，不携带访问证明、邀请片段、Cookie、CSRF、正文或运行URL，也不自动把成员链接转换成公开链接。普通页面复制仍仅含修订与页面。明确选择页面会清除线程目标，浏览器前进后退可恢复有效目标；范围或身份变化清空旧详情，取消与代次检查拒绝迟到响应。链接定位线程，不定位特定消息页；复制链接不含anchor或elementTarget，线程数据及凭据不传入原型iframe，仅用户明确采集/定位的位置元数据通过独立通道传递。

分页pageIndex为0–10000、pageSize为1–100；线程按公开updatedAt降序、ID升序，消息按createdAt升序、ID升序。公开消息先按visibility过滤再计数、分页，不能暴露内部备注内容、数量、时间或其他元数据。内部备注不改变线程公开updatedAt、状态、configVersion或排序；无额外messageCount。公开新回复会更新updatedAt，访客回复自动将resolved重开并只递增一次状态版本；PM公开回复保留原状态。只有状态转换改变configVersion；同版本同状态请求无额外状态事件，陈旧expectedVersion返回409。

text经strip后为1–4000个Java字符，拒绝Unicode空白文本，仅按纯文本存储和显示，不解释HTML或Markdown。state/visibility仅接受上述精确字符串，数字枚举或未知值返回400。所有写入必填1–128个可打印ASCII非空白字符的clientRequestId。当前作者、操作和完整范围共同隔离幂等键，指纹包含文本、可见性、expectedVersion等语义字段；重新授权后先重放回执，再检查限频和CAS。同键同内容返回原资源当前结果，不重复消息、事件或旧状态转换；同键不同内容返回409 / `PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT`。网络结果不明确时保留原键并由用户明确重试，不能自动重新投稿。

访客新写入使用独立限频：每项目每小时300次、每保障等级与guestId每小时60次；幂等重放不重复占用次数，PM写入不占该额度。线程/消息、领域事件outbox和回执同事务，失败整体回滚。基础版只保留30天领域事件，由现有周期每次最多清理50条，不建立业务发送任务或调用邮件通道；事件到期不删除线程或消息。

安全错误为403 / `PROTOTYPE_HUB_REVIEW_COMMENTS_DISABLED`、403 / `PROTOTYPE_HUB_REVIEW_SESSION_REQUIRED`，后者允许显式重新验证但不能自动提交；线程缺失或不属当前本人范围统一404 / `PROTOTYPE_HUB_REVIEW_THREAD_UNAVAILABLE`，页面无效为404 / `PROTOTYPE_HUB_REVIEW_PAGE_INVALID`，状态CAS冲突为409 / `PROTOTYPE_HUB_REVIEW_THREAD_CONFLICT`。原分享、Origin、Cookie、CSRF和429限频错误保持，不回显输入或内部备注信息。

### 成员线程负责人

负责人仅用于成员预览中选中的已有线程，不授予项目、版本或分享访问权，也不发送通知。以下接口基于 `/prototype-hub/versions/{versionId}/review-threads/{threadId}`，始终提交当前 `{revisionId,pageId}` 并校验其与线程的完整归属；详情和候选要求版本query，设置/清除要求版本save，各项同时要求当前项目EDIT或既有有效管理员例外。公开分享没有对应入口，原Thread投影不增加负责人字段，公开更新时间、状态configVersion、消息计数和排序均不受分派影响。

| 请求 | 额外输入 | 结果 |
| --- | --- | --- |
| `POST /assignment/_detail` | 无 | Assignment |
| `POST /assignment/_candidates` | `{pageIndex:0,pageSize:20,keyword?}` | `{userId,name}`的标准PagerResult |
| `PUT /assignment` | `{assigneeId,expectedVersion,clientRequestId}` | Assignment；assigneeId为null时清除 |

Assignment为 `{threadId,assignmentVersion,updatedAt,assignee:null|{userId,name,available}}`；初始assignmentVersion为0、updatedAt为null。name为最多128字符的分派姓名快照。available表示该账号当前启用且仍是本项目owner或editor，不是资源权限凭据。停用、撤员或角色变化使其不可用，不自动改派；同一账号重新启用或重新成为合格成员后可再次可用。账号删除会同事务清除负责人，避免以后重建相同ID继承旧分派。

候选仅包含当前启用的项目owner/editor，去重后按name升序、userId升序排列；不会把无项目绑定的管理员、查看者或其他平台账号列为候选，不返回username、邮箱。pageIndex为0–10000，pageSize为1–50，默认分别0、20；keyword最多100字符，按姓名字面包含匹配，total为服务端真实数量。详情独立加载，不为线程列表逐条查询负责人。

设置/清除的expectedVersion必须为非负整数，使用独立assignmentVersion，不能传线程状态configVersion；assigneeId必须为有效字符串或null，空白或非字符串无效。当前授权先于幂等重放；分派使用独立操作指纹，包含完整范围、目标（清除单独区分）及expectedVersion。同键同语义返回当前Assignment，不恢复原目标或重复事件；旧目标已不可用不妨碍有效旧键重放。同键不同语义返回409幂等冲突。新操作先检查并发版本，再校验非空目标当前资格，即使仍选原目标也不能绕过停用或撤员；同版本同合格目标不改变版本/时间/事件但记录回执，清除未分派目标也为无变更。实际设置或清除只增加assignmentVersion、更新时间，并同事务写入thread.assigned/thread.unassigned事件与回执。

并发冲突后只刷新负责人并由用户重新确认，不自动覆盖；网络结果未知保留原键和原请求供手动重试。操作不提交或清空回复文字、图片、状态操作和页面选择。分派内容只留在成员外壳内存，不传入公开分享、URL、持久存储、原型iframe或postMessage。当前不提供全局工作队列、主副负责人、自动转交或通知发送。

## HTML 文件夹上传

可以上传已有 ZIP，也可以选择已从 Axure 等工具导出的 HTML 文件夹。文件夹在浏览器 Worker 中打包为 ZIP，保留全部所选文件及中文、空格、嵌套子路径，只剥离所选目录本身这一层；打包完成后仍需确认上传。空目录不由浏览器文件列表表示，零字节文件会保留。此功能不读取 `.rp`，不监听目录变化，也不自动采集本地预览。

两种来源使用相同的已登录 multipart 接口，字段为 `versionName`、`description` 和 `file`：

| 操作 | 请求 | 结果 |
| --- | --- | --- |
| 新建版本 | `POST /prototype-hub/projects/{projectId}/versions` | 创建逻辑版本，接受 `Idempotency-Key`，仍受项目版本容量约束 |
| 更新已有版本 | `PUT /prototype-hub/versions/{id}` | 校验完成后新增不可变修订并切换当前指针；不增加逻辑版本占用 |

浏览器文件夹入口采用保守预算：最多 5000 个文件、合计 128 MiB、单文件 64 MiB；输入大小预算用于控制浏览器负担，不表示固定内存峰值。超限、浏览器不支持目录选择/Worker 或打包失败时，可使用原有 ZIP 入口。ZIP 入口的浏览器上限仍为 500 MiB；后端独立执行配置中的上传大小、解压大小、条目数、路径和文件类型校验，其默认值分别为 ZIP 500 MiB、解压 2048 MiB、20000 条目。前端预算不会放宽服务器策略，目录中的不合法路径也不会被静默过滤后上传。

打包进度、上传进度及服务器处理状态分别展示。取消打包会终止本地 Worker；取消 HTTP 只结束浏览器等待，不能保证服务端尚未提交。网络中断或响应丢失时不会自动重发创建请求；同一弹窗保留原包和元数据，手动重试沿用原幂等键，后端按下节规则返回首次结果。更换内容或重新打开弹窗代表新的创建意图。

目录选择依赖浏览器的 [`webkitdirectory` / `webkitRelativePath`](https://developer.mozilla.org/en-US/docs/Web/API/File/webkitRelativePath) 能力；打包使用 [fflate](https://github.com/101arrowz/fflate) 的流式 ZIP。当前验证范围为本机 macOS 的 Chrome 与合成 HTML 资源；Safari、Firefox、Windows 及真实 Axure 导出包尚未验证。浏览器兼容与真实 Axure 导出包兼容是不同边界，上传及预览仍执行既有权限和 opaque sandbox 策略。

### 版本替换的幂等与结果查询

`PUT /prototype-hub/versions/{id}` 接受可选 `Idempotency-Key`，格式与创建请求相同。替换元数据、来源字段、`expectedRevisionId` 和原始 ZIP 字节共同定义请求意图。相同当前账号、逻辑版本和键的相同意图返回首次成功的 `revisionId`，而 `currentRevisionId` 保持当前真实值，不重复生成修订或回拨当前指针。同键不同内容返回 `409 / PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT`。未提供键的已发布客户端保持普通替换和并发校验行为。

`GET /prototype-hub/versions/{id}/upload-operations/{key}` 需要当前版本 `query` **和** `save` 动作及项目 `EDIT`，成功回执返回 `{status:"succeeded",versionId,revisionId,currentRevisionId}`；没有成功回执返回 `{status:"not_found",versionId:null,revisionId:null,currentRevisionId:null}`。`not_found` 不代表请求没有在途，也不证明上传失败。响应丢失时先查原键，重试仍保留原 ZIP、元数据、前置修订及原键，不能换键自动重投。

成功重放先于旧 `expectedRevisionId` 冲突检查，因此原请求成功后仍可用原键查询或重试；新的意图使用过时前置修订继续返回 `409 / PROTOTYPE_HUB_VERSION_CONFLICT`。所有查询、重放和提交继续检查当前账号及项目权限。回执与新修订在同一短事务提交，文件接收及散列在事务之外；失败候选不改变已有可预览修订。

## 原型容量与创建重试

同一数据库的部署按服务端有效额度控制项目总量和每项目逻辑版本量，缺省均为 **5**。项目按全部保留的项目根计数，逻辑版本只统计活动记录。两种用量均与操作者、列表筛选和应用副本无关。编辑项目及 `PUT /prototype-hub/versions/{id}` 更新 ZIP 仅增加修订，不增加逻辑版本占用。历史数据库已有超限数据时仍可启动、读取、分享、修改和删除，只拒绝继续新增或占额恢复；项目仍有活动版本时须先删除版本再删除项目，保留的已删除版本不占用额度。

以下路径相对于后端 API 根路径，响应列给出统一响应体的 `result`：

| 请求 | `result` | 权限 |
| --- | --- | --- |
| `GET /prototype-hub/projects/_usage` | `{installationId, projects: Capacity}` | `prototype-hub-project` 的 `query` |
| `GET /prototype-hub/versions/_usage?projectId=…` | `{projectId, versions: Capacity}` | `prototype-hub-version` 的 `query`，项目须可见 |

`Capacity` 包含 `used`、`limit`、`remaining`、`overLimit`、`canCreate`。有限额度下 `remaining=max(0,limit-used)`；达到上限时 `canCreate=false`，只有超过上限时 `overLimit=true`。对应维度不限时，`limit=-1`、`remaining=-1`、`overLimit=false`、`canCreate=true`，`used` 仍为实际用量。前端以服务端 `canCreate` 判断容量准入，不将不限额度作为分母；操作权限、资源状态和幂等校验继续独立生效。`installationId` 是随数据库持久保存的 UUID，重启和数据库备份恢复不会主动重置，详见[数据说明](DATA.md)。项目占用包含在用、归档、回收站及到期后仍待文件清理完成的项目根记录。软删不释放项目额度，恢复同一个已计入项目不重复扣额；操作权限、父子状态与30天恢复期限仍独立校验。只有自动永久清理完成并确认对应持久化文件清理任务全部结束后，才删除项目根记录并释放名额；失败或等待重试仍占额。版本占用仍按活动逻辑版本统计，本次不改变版本回收站口径。用量为查询时快照，创建时仍由服务端事务重新校验。

`POST /prototype-hub/projects` 与 `POST /prototype-hub/projects/{projectId}/versions` 接受可选的 `Idempotency-Key` 请求头。提供时须为 1–128 个可打印 ASCII 非空白字符；客户端对同一次创建意图的失败重试沿用该键，修改创建内容或开始新的创建意图时换键。键按当前用户、创建动作和所属项目绑定；项目元数据、版本元数据及原始 ZIP 字节的 SHA-256 参与请求指纹。相同键与内容在重新校验当前项目访问范围后返回首次创建的同一资源，不再占用容量；版本创建重放中的 `revisionId`、名称和说明对应原成功快照，`currentRevisionId` 与 `revisionCount` 对应当前真实状态，重放不会把当前指针切回旧修订；失去范围后不能借旧回执读取资源。内容不同或该资源的删除记录尚未永久清理时返回冲突，不重新创建。30 天到期后，后台永久清理资源及其回执，旧键的去重期限随之结束；后续请求可能按当前权限和容量创建新 ID。回执与资源在同一事务提交，回执不保存原始键或完整请求；上传重放会清理本次临时文件。未提供键的客户端保持普通 POST 语义，不保证重复请求只创建一次。

| HTTP 状态 | 错误码 | 含义 |
| --- | --- | --- |
| 409 | `PROTOTYPE_HUB_PROJECT_LIMIT_REACHED` | 工作区项目已达上限 |
| 409 | `PROTOTYPE_HUB_VERSION_LIMIT_REACHED` | 当前项目版本已达上限 |
| 400 | `PROTOTYPE_HUB_IDEMPOTENCY_KEY_INVALID` | 请求键格式无效 |
| 409 | `PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT` | 同键内容不一致，或首次创建的资源尚处于保留的删除状态 |

更改 API/DTO/错误语义时同时更新前端请求类型与契约测试。当前完整接口以实际运行版本 OpenAPI 与源码为准，不能用旧审计路由数量宣称逐路由验收。

## 统计概览与分享访问确认

`GET /prototype-hub/statistics?days=7`（或`30`）复用`prototype-hub-project:query`，并重验活跃账号、当前项目范围和有效ADMIN角色/绑定。`projectCount`统计当前可读非软删项目，`versionCount`统计其非软删逻辑版本，均包含归档；修订不充当版本。无`prototype-hub-version:query`时`versionCount=null`。有效分享及PV进一步限定可管理分享的项目角色（owner/editor/有效ADMIN）；viewer不会因为通用share动作而获得分享管理统计。无`prototype-hub-share:query`时`shareCount/visits/trend/ranking=null`，而不是零。

响应含`timeZone=Asia/Shanghai`、含今天的`fromDate/toDate`、Unix毫秒`collectedSince`、`retentionDays=35`及上述四项指标。`trend`按日期升序最多30项`{date,visits}`，起算日前为null，已采集日期没有确认事件为0；起算当天只有起算时间之后的数据。`ranking`是同一窗口和分享管理scope内最多10个非零项目`{projectId,projectName,visits}`，按访问量降序、ID升序稳定排列。有效分享排除停用、撤销、过期、无有效修订或祖先软删；历史访问仍按当时实际修订归属，不随current移动，但项目/版本当前不可见时不返回其历史。

公开分享成功访问授权响应增补可选`visitTicket`，未通过密码条件时为null。外层预览实际成功加载后调用`POST /prototype-hub/public/shares/{token}/{accessKey}/revisions/{revisionId}/visits`，请求`{"ticket":"…"}`，成功（含同票重放）为标准`result=true`。服务端推导全部归属和首次接收时间，不接受客户端项目/修订/时间字段；同票并发或重试只保存一行，刷新重新打开可有新票，同一外层切页不累加。信息读取、密码表单/失败、资源HTTP、目录或内部预览不计数。

该POST复用既有精确Origin及`Sec-Fetch-Site`校验，开发代理须正确设置`prototype-hub.review.trusted-origin`；不要求先创建访客身份或携带身份Cookie。票据24小时有效，绑定分享、版本、修订和当前分享配置，使用独立服务端持久密钥；公开或旧运行凭据均不能签发。票过期/篡改为403，分享/祖先失效沿现有403/404语义。采集是与资源读取分离的尽力确认，失败不得阻止浏览；PV不是UV、人数、合规审计或绝对精确测量，不从通用日志回填。


## Installation credential verification

`GET /prototype-hub/license` requires `prototype-hub-license:query` and a currently active `ADMIN` role. `POST /prototype-hub/license/_import` additionally uses the `save` action and the same live administrator check. Project membership alone grants no access. The import body is `{ "document": "<complete JSON envelope>" }`, at most 64 KiB of UTF-8. It returns `{result:"imported"|"unchanged",status:<current status>}`. Import errors preserve the last accepted record. A timeout does not prove failure: read the current status and compare its accepted fingerprint before retrying the identical document.

Status contains `schemaVersion`, persistent `installationId`, `status` (`missing`, `valid`, `untrusted`, `invalid`, `not_yet_valid`, `unsupported`), `trustConfigured`, nullable `acceptedCredential` (licenseId, sequence, fingerprint, acceptedAt, keyId), nullable `verifiedEntitlements`, `freeEntitlements`, `enforcedCapacity`, `trialActivation`, and `advancedEntitlements`. Only `valid` returns verified declarations. Free defaults remain five projects and five logical versions per project. Verified declarations are separate from actual admission. Capacity and advanced features are independently authorized; capacity expansion never grants feature IDs. The optional pure `PrototypeCapacityPolicy` extension resolves already verified declarations to finite actual capacity. Without an extension admission is always five projects and five logical versions per project. `enforcedCapacity` retains `projectLimit`, `versionLimit`, `source` (`free` or `license`) and adds `projectVersionLimits`, a map from project ID to its actual version limit; omitted IDs use `versionLimit`. Existing usage APIs continue to return actual `Capacity` values. Clients use server admission results rather than computing limits from declarations. Missing or invalid credentials do not stop existing basic browsing, sharing, exports or authentication-only OTP.

The supported v2/v3 envelope has exactly `keyId`, `payload`, `signature`. The v2 payload has exactly: `schemaVersion:2`, `licenseId`, `sequence`, `orderId`, `installationId`, `customer`, `edition`, `features`, `maxProjects`, `maxVersionsPerProject`, `issuedAt`, `notBefore`, `trialEndsAt`, `maintenanceUntil`. P is the installation-wide project total; V is the logical-version total for each existing and future project. Both are integers from five to 2,147,483,647. This model does not add blocks or bind capacity to a project ID. Old v1 payloads and mixed old/new fields are rejected; there is no automatic rights migration. Nullable dates must be explicit `null`. Dates are Unix milliseconds within `0..8640000000000000`; sequence is a positive JS-safe integer. Features are at most 64 unique identifier strings. Identifiers use `[A-Za-z0-9._-]{1,64}`. Installation identity is a canonical UUID. Customer names are nonblank, at most 256 UTF-16 code units, valid Unicode without C0 control characters. Duplicate/unknown fields, trailing JSON, fractional numbers and excessive nesting are rejected.

A v3 payload contains the same fields with `schemaVersion:3` plus mandatory `trialDurationDays`. Permanent editions use `edition:"permanent"`, `trialDurationDays:null`, `trialEndsAt:null`; an empty feature list is valid for capacity-only licenses. Trials use `edition:"trial"`, `trialDurationDays:30`, `trialEndsAt:null` and at least one explicit feature ID. The issuer does not choose a trial start or end time. Schema1 remains unsupported.

Canonical bytes use compact JSON UTF-8, recursively sort object keys lexicographically by UTF-16 code units, preserve array order, do not escape non-ASCII characters, and use standard JSON escaping for quotes and backslashes. Signing input is the canonical `{keyId,payload}` object. The algorithm is fixed Ed25519; signature is exactly 64 bytes encoded as unpadded canonical Base64url. The SHA256 lowercase hexadecimal fingerprint covers the canonical full envelope including signature. Clients never supply the trust key or algorithm. Only explicitly configured X509 DER public keys (standard Base64) are accepted. No private key or credential issuer ships in the application; an empty trust map rejects imports.

`verifiedEntitlements` contains only `customer`, `edition`, `features`, `maxProjects`, `maxVersionsPerProject`, `issuedAt`, `notBefore`, `trialEndsAt`, `maintenanceUntil`, `schemaVersion:2|3`, `trialDurationDays` (null for v2). It has no legacy project-grant fields. The top-level status schema and downloaded installation-request schema remain 1; these are separate contracts. An already accepted old test credential is reported as `unsupported`, with null verified claims and the accepted summary retained. Importing a v1 document returns `PROTOTYPE_HUB_LICENSE_SCHEMA_UNSUPPORTED`; no installed identity, sequence, project or file is cleared.

Accepted records are full replacements. Within the existing license lineage, a newer sequence replaces the previous one, the same sequence and canonical document is idempotent, and older sequences or different content at the same sequence are conflicts. A different lineage is a conflict requiring issuer review. A key rotation therefore requires a newer signed sequence. `issuedAt` and `notBefore` must not be in the future at import. The receiver validates the full replacement and lineage; issuer approval prevents reductions to already issued permanent P/V/features. The receiver does not infer purchase history or reject every manually signed trusted downgrade. Maintenance expiration never terminates permanent runtime capacity or permanent feature grants.

`trialActivation` is `{startedAt,endsAt}` with nullable Unix milliseconds. The first successful valid v3 trial import sets the persistent start in the same locked acceptance transaction, even when no Pro module is installed. The end is exactly start plus `30 × 24` hours. Reads, failed imports, replay, higher sequence, replacement, restart and other instances never reset it. Importing a trial is therefore a consuming action; uninstalling Pro does not pause the clock. Old v2 trials retain their signed absolute declaration but never start the relative clock.

`advancedEntitlements` is `{moduleAvailable,status,features}`. Status is one of `module_unavailable`, `not_licensed`, `permanent`, `trial`, `expired`, `legacy_trial`, `not_started`. Only active `permanent`/`trial` snapshots contain usable exact feature IDs. With no `PrototypeAdvancedFeaturePolicy`, the community application reports `module_unavailable` and no usable features. The optional Pro policy maps v2 absolute trials to `legacy_trial` (reissue v3), and v3 trials to the persistent receipt. At the exact end instant advanced admission fails; existing data and permanent capacity remain. Explicit IDs do not imply that every named business module is installed or implemented.

Business modules use `PrototypeEntitlementProvider.currentAdvanced()` or `requireFeature(featureId)` at admission/retry boundaries. These reread current trust and persistence per subscription; they never cache approval or replace account/action/project authorization. Unlicensed, unavailable or wrong exact IDs fail with 403 `PROTOTYPE_HUB_ADVANCED_FEATURE_UNAVAILABLE`; an expired trial fails with 403 `PROTOTYPE_HUB_ADVANCED_TRIAL_EXPIRED`. Persistence failures propagate rather than grant access. Existing basic OTP remains independent.

The installation request downloaded by the administrator contains only `{schemaVersion:1,installationId,algorithm:"Ed25519",purpose:"prototype-hub-license-request"}`. Query responses never return the original envelope, signature, order ID, statistics signing key or private keys. Existing menus and user homepage selections are retained; the optional `prototype-hub/License` entry uses the independent installation actions.


## 固定修订原始图片与 SVG

内部成员使用 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/assets`；所有入口要求当前有效账号、`prototype-hub-version.query` 与当前项目 READ 的交集，修订须真实属于该逻辑版本和项目。列表与导出固定显式修订，不自动切换最新修订；分享 token、guest 或预览凭证不授予此下载权限。

`GET` 保留原参数；`POST /_query` 接受相同分页和可选 `search/terms` JSON，完整清单筛选后才计算 total/totalBytes 和分页。`GET` 参数为 `pageIndex`（默认0，0–10000）、`pageSize`（默认50，1–100）、`search`（最长256字符，忽略大小写的原路径字面包含，`%`/`_` 为普通字符）。结果沿统一 `result` 封装：`{projectId,versionId,revisionId,manifestSha256,pageIndex,pageSize,total,totalBytes,assetCount,assetBytes,data}`；`data` 项为 `{path,size,sha256,mediaType}`，仅包含保存清单中的 `image/*`（包括 SVG），按原始路径 Java 字符串自然顺序排列。`total/totalBytes` 属于筛选集合，`assetCount/assetBytes` 属于完整修订资产集合；不返回存储路径或运行凭证。

三个 POST 子路径 `/_file`、`/_zip`、`/_manifest` 使用相同 JSON：

```json
{"expectedManifestSha256":"64位小写十六进制SHA256","all":false,"paths":["图片/logo.svg"]}
```

`paths` 最多20000项，须是清单中的精确、唯一原路径；`all=false` 必须非空，`/_file` 仅接受一个路径。ZIP/JSON 可传 `all=true,paths=[]`，表示该修订的全部资产，与列表 search 无关。POST 成功直接返回附件字节，不使用 JSON 成功封装；原始 SVG 始终 attachment。响应包含 UTF-8 `filename*`、`private, no-store`、`nosniff` 和 `no-referrer`。

ZIP 保留原始相对路径，并附 `META-INF/prototype-assets.json` 对账清单。单独 JSON 及 ZIP 内 JSON 的字段均为 `{formatVersion:1,projectId,versionId,revisionId,manifestSha256,total,totalBytes,files:[{path,size,sha256,mediaType}]}`，集合与本次所选文件一致；哈希来自经实际源字节复核的不可变清单。单文件返回原始字节，ZIP 不改写图片/SVG 内容。

| 状态与错误码 | 含义与恢复 |
| --- | --- |
| 400 `ASSET_SELECTION_INVALID` | 空、重复、越界或不属于清单的选择，重新选择 |
| 409 `ASSET_MANIFEST_CONFLICT` | 预期清单哈希不一致，重新读取该固定修订 |
| 409 `ASSET_MANIFEST_UNAVAILABLE` | 保存清单缺失或损坏，由管理员核查，不猜测文件集合 |
| 409 `ASSET_CONTENT_UNAVAILABLE` | 源文件缺失、大小或 SHA256 不一致，核查存储备份后重试 |
| 413 `ASSET_EXPORT_LIMIT_EXCEEDED` | 超过文件数、输入、输出或 JSON 预算，缩小选择 |
| 429 `ASSET_EXPORT_BUSY` | 四个导出槽已满，稍后重试 |
| 401/403/404 | 沿既有身份、通用动作和项目/版本/修订范围语义，不返回部分附件 |

参数格式错误沿既有400校验响应。读取保存清单后，每个所选源文件复制前再次读取当前授权，全部准备完成后再次检查当前账号、动作、项目范围和软删除状态，才发送附件。准备失败不会发送部分成功包；已经发送的字节无法远程收回。

## 固定页面文案清单

内部成员入口为 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/pages/{pageId}/copy-inventory`。revisionId/pageId 必须共同匹配唯一清单页面，不回退current，不接受文件路径。query动作与当前项目READ取交集，save动作与EDIT取交集；不提供分享或guest入口。

| 方法及后缀 | 输入与结果 |
| --- | --- |
| `GET` | 上下文，未提取为NOT_EXTRACTED，不写数据 |
| `POST /_extract` | `{clientRequestId}`；首次提取后返回READY/EMPTY。重提仅返回原快照，不覆盖人工或刷新提取规则 |
| `POST /entries/_query` | `{pageIndex:0,pageSize:20,keyword?,kind?,hasRequirement?}`；返回 `{snapshot,data,total,pageIndex,pageSize}` |
| `POST /entries` | `{clientRequestId,text,businessTerm?,note?,requirementUrl?}`；新增MANUAL，返回 `{inventoryVersion,entry}` |
| `PUT /entries/{entryId}` | 同维护字段加 `expectedVersion`；MANUAL必须有text，STATIC必须省略text，仅维护业务词、备注及链接 |
| `POST /entries/{entryId}/_delete` | `{clientRequestId,expectedVersion}`；仅MANUAL可删，返回 `{inventoryVersion,deleted:true}` |
| `POST /_export` | `{format:'csv'或'json',expectedVersion}`；导出本固定页**全部**静态和人工条目，忽略列表页码、关键词及筛选 |

snapshot包含projectId/versionId/revisionId/pageId/pagePath、manifestSha256/fileSha256、snapshotId、extractorVersion、extractionState、limitReason、staticComplete、dynamicTextGap、staticCount/manualCount、configVersion、extractedAt。NOT_EXTRACTED的snapshotId/extractorVersion/configVersion/extractedAt为null，计数为零。staticComplete仅READY/EMPTY为true；dynamicTextGap始终为true，表示需要作者补充动态文案。

entry包含id、kind（STATIC/MANUAL）、text、businessTerm、note、requirementUrl、occurrenceCount、occurrences、configVersion、createdAt、updatedAt。occurrences为完整 `{ordinal,sourceKind}` 数组，分类为DOCUMENT_TITLE/TEXT/ALT/TITLE/PLACEHOLDER/ARIA_LABEL/BUTTON_VALUE；MANUAL为空数组、次数为零。所有字段作为纯文本展示，不执行HTML。可选维护字段省略保存空串；人工text必填非空白，保留其原始文字与换行。NUL、不配对UTF16及超长输入显式400，不清洗后写入。

静态提取沿BOM/meta charset，否则UTF8，解析源标题、body文本节点、alt/title/placeholder/aria-label及button/submit/reset input value。排除script/style/template/noscript/textarea子树和其他input value；不执行JS、不请求外部链接、iframe或资源，不推断CSS计算可见性。HTML实体解码后统一Unicode空白、去首尾空白，按规范化文字精确去重，保留所有出现序号；隐藏状态的源字面量可能包含在内。静态原文、出现处和固定身份不可修改或删除，同一文案的人工元数据作用于本页全部出现处。

固定预算：HTML 2MiB、去重静态2000条、完整出现处10000个、全部去重静态原文UTF16长度总和2097152；人工最多200条、text 2000、业务词200、备注2000、链接2048个UTF16单位。任何提取预算越界均无部分静态条目，持久化LIMIT_EXCEEDED与原因SOURCE_BYTES/STATIC_ENTRIES/STATIC_OCCURRENCES/STATIC_TEXT及回执，**提交后**返回422 `PROTOTYPE_HUB_COPY_INVENTORY_LIMIT_EXCEEDED`。GET可读取失败原因，EMPTY/LIMIT_EXCEEDED均可直接新增人工；NOT_EXTRACTED新增返回409。超大源只验证清单身份与实际大小，不声称已完整读取或散列。

分页pageIndex为0–10000、pageSize为1–100、默认0/20。kind可省略或为精确STATIC/MANUAL；hasRequirement为可选布尔。keyword最多100个UTF16单位，去首尾空白后对text/businessTerm/note执行数据库大小写不敏感字面包含（`%`、`_`、反斜杠不是通配符）。COUNT与分页使用完全相同固定scope及筛选，排序为STATIC在前、首次出现序号、createdAt、id升序；越界页为空，保留实际total及请求页码，不接受客户端total/排序/rePaging覆盖。

人工链接仅允许有host、有效端口的HTTP(S)，禁止账号信息、控制字符或空白，不抓取、不自动关联外部需求。每次写及回执重放前重验当前账号、菜单动作和项目权限。条目expectedVersion陈旧返回409 `PROTOTYPE_HUB_COPY_INVENTORY_CONFLICT`；整页configVersion每次成功变更仅增一次。强制请求键为1–128个可打印非空白ASCII；未知结果保留原键、输入和固定scope重试，相同键改语义返回既有IDEMPOTENCY_CONFLICT；删除后的人工条目不因旧创建重放复活。草稿不得自动转移到其他修订或页面。

导出锁内检查整页expectedVersion并取得一致全量DB数据，事务完成后才格式化，发送附件前重验READ。JSON为 `{formatVersion:1,snapshot,entries}`，保留保存的原文。CSV为UTF8 BOM、CRLF、RFC4180全单元格引用：固定列 `recordType,projectId,versionId,revisionId,pageId,snapshotId,inventoryVersion,pagePath,manifestSha256,fileSha256,extractorVersion,extractionState,limitReason,staticComplete,dynamicTextGap,id,kind,text,businessTerm,note,requirementUrl,occurrenceCount,occurrences,configVersion,createdAt,updatedAt`。首行为SNAPSHOT记录（空清单仍保留身份），后续ENTRY行重复固定身份；occurrences为一格JSON。首个非空白/控制字符为`= + - @`或原始首字符为TAB/CR/LF的字符串格加前导单引号防公式，双引号转义；此保护不改变JSON。输出最多64MiB，超限422且不发送部分正文；四个请求级导出槽满返回429。附件使用安全摘要文件名、private/no-store、nosniff、no-referrer，不返回存储路径、原始HTML或凭据。


## Permission-scoped basic search

`POST /prototype-hub/search/_query` is an authenticated, read-only member endpoint. It requires the existing `prototype-hub-version:query` action and current active project membership. `COPY` and `MATERIAL` use project READ; `FEEDBACK` retains project EDIT, including public messages and internal notes. A viewer cannot search feedback. Valid ADMIN exceptions follow the existing project scope rules. Guest/share credentials do not authorize this endpoint.

The body requires `type` (`COPY`, `MATERIAL` or `FEEDBACK`) and either a literal `keyword` of 1–100 characters after stripping surrounding whitespace or a nonempty normalized `terms` tree. When both are supplied they combine with AND; empty keywords plus empty groups remain invalid. Optional `projectId`, `versionId` and `revisionId` only narrow the authorized scope; IDs contain 1–64 letters, digits, `_` or `-`. `pageIndex` defaults to 0 (0–10000); `pageSize` defaults to 20 (1–50). Each type has its own database count and page, sorted by source update time descending and source ID ascending. Out-of-range pages remain empty with the real total; count and rows do not promise a concurrent-write snapshot. Keywords are request-body data, not URL parameters.

- `COPY`: already collected static/manual text, business terms, notes and fixed page paths. Pages without collected entries are not included.
- `MATERIAL`: file names, manually declared source tool/name/notes, and successfully extracted document text. Source URLs, image text, unextracted/failed document contents and external pages are not searched. Search itself never prepares missing text; an EDIT member can prepare it from the fixed material workspace.
- `FEEDBACK`: message text, with one result per matching message. `sourceId` is the message ID, while `threadId` identifies its original thread. Internal notes remain internal; this does not grant new feedback permissions.

The regular `PagerResult` contains `data`, `total`, `pageIndex` and `pageSize`. Rows contain `type`, `sourceId`, `projectId`, `projectName`, `versionId`, `versionName`, `revisionId`, `revisionCreatedAt`, `pageId`, `pagePath`, `threadId`, `title`, `snippet`, `matchField`, `visibility`, `materialType` and `updatedAt`. Unrelated fields are null. Revision identity is fixed, and no revision number is synthesized. Titles and snippets are plain text bounded to 160 and 240 Unicode code points; render them as text, including any apparent HTML. `matchField` names a matching source field, including `textContent` for a document-body match; the title remains the original filename. With terms only, one positive text equality or contains condition identifies its field. Other conditions return `matchField=conditions` and a neutral title excerpt. No full document, storage path, manifest, account/visitor identity or access credential is returned.

Search does not generate public links or replace source authorization. Opening the fixed source rechecks existing preview, material and feedback permissions. Deleted projects/versions and missing or inconsistent parent chains are excluded before count and paging. Changes, removals and membership revocation affect subsequent queries without reindexing.

Material source navigation may include the opaque `materialId` together with its fixed revision and controlled materials tool marker. The workspace uses the direct metadata endpoint to locate that exact material, even outside the current list page. It does not scan all pages, add a synthetic list row or put the keyword/document text in the URL. Missing, deleted, mismatched or revoked sources keep the existing authorization failures.

## Local runtime diagnostics

`GET /prototype-hub/diagnostics` requires `prototype-hub-diagnostics:query` and a currently active `ADMIN` role. Both are rechecked before returning the snapshot. The standard result envelope contains `schemaVersion: 1`, `collectedAt` (Unix milliseconds at collection start), `complete` and five fixed `checks`: `database`, `storage`, `cleanup`, `mail`, `license`. Responses use `Cache-Control: no-store`. If current authorization cannot be revalidated (for example the authentication database is unavailable), the request fails closed rather than returning a partial snapshot.

Each check has `status` (`ok`, `warning`, `error`, `timeout`), a fixed `code`, and typed `data`. A failed/empty probe returns `error / UNAVAILABLE / null`; after three seconds it returns `timeout / TIMEOUT / null`. Probes run independently without retry, so the result is an observation over a short interval rather than a transaction. `complete` means every check supplied data; a warning with data remains complete.

| Check | Allowed data / meaning |
| --- | --- |
| database | `projects: {used, limit, remaining, overLimit, canCreate}` from actual capacity usage; retained soft-deleted projects still count. `-1` retains unlimited semantics where supported by the capacity provider. |
| storage | `writable`, `freeBytes`, `minimumFreeBytes` (10485760), `scope: nearest_existing_parent`; reads the nearest existing storage ancestor without creating or writing a file. This does not verify stored content or directory ownership. |
| cleanup | `pending` counts all persisted file-cleanup tasks; `due` counts recognized types due at `collectedAt`; `retried` counts tasks with prior failed attempts; `unknown` counts unrecognized types, which remain retained. No retry or deletion is triggered. |
| mail | `configured`, plus this application's SMTP worker `active`, `queued`, `completed`, `rejected` counts. Configuration presence is not connectivity, authentication, acceptance or delivery proof; the probe never connects or sends. |
| license | `status`, `trustConfigured`, `capacitySource`, `projectLimit`, `versionLimit`, `advancedModuleAvailable`, `advancedStatus`, `enabledFeatureCount`; no credential document, customer, installation ID, lineage, key ID, fingerprint or feature identifiers. Unknown extension status strings become `unknown`. |

Warning codes are `CAPACITY_EXCEEDED`, `STORAGE_UNAVAILABLE`, `CLEANUP_BACKLOG`, `MAIL_NOT_CONFIGURED`, `SMTP_BUSY`; normal data uses `OK`. No arbitrary exception text, filename, path, host, recipient, identity or configuration map is returned. The UI exports the already displayed snapshot as JSON and does not collect again for export. This read-only view performs no repair, sends no telemetry, and is not a release/security scan or full backup/integrity assessment.


## 固定页面区域功能说明

内部成员在 `/prototype-hub/versions/{versionId}/element-descriptions` 管理人工说明；菜单 `query` 与当前项目 READ 取交集，全部写入使用菜单 `save` 与当前 EDIT 取交集。分享、guest 和预览资源会话不授予此能力。每次操作重验活跃账号、项目成员及未软删的项目/版本，不接受客户端项目归属或文件路径。

| 方法及路径 | 请求 |
| --- | --- |
| `POST /_query` | `revisionId,pageId,keyword?,pageIndex?,pageSize?` |
| `GET /{id}?revisionId=…&pageId=…` | 按固定范围重读单项，供冲突恢复 |
| `POST /` | `revisionId,pageId,title,purpose?,inputRules?,permissionRules?,navigationRules?,notes?,anchor?,clientRequestId` |
| `PUT /{id}` | 与创建相同的完整替换正文，再加 `expectedVersion` |
| `POST /{id}/_delete` | `revisionId,pageId,expectedVersion,clientRequestId` |

`revisionId` 必须是指定版本的固定修订，`pageId` 必须是不可变清单里的真实叶子页。列表默认每页20项，上限100；`pageIndex` 从0起且最多10000，`keyword` 最长120，按标题字面包含匹配，百分号和下划线不解释为通配符。所有范围/标题条件先于数据库 COUNT/LIMIT。

`title` 必填且最多120字符；`purpose/inputRules/permissionRules/navigationRules` 各最多2000，`notes` 最多4000，省略或null的可选正文规范为空串。全部字段是普通文本，不解释HTML、URL或代码；正文和标题筛选拒绝数据库文本不支持的 NUL（U+0000），保留制表符与换行。可选 `anchor` 完整复用 `root-document-css-px-v1` 点/矩形/椭圆校验，仅表示当时的静态几何；不读取DOM语义、不跨frame、不随新修订迁移，也不赋予访问权限。

成功记录返回 `id,projectId,versionId,revisionId,pageId`、六个文本字段、可空的 `anchor` 及 `configVersion,createdAt,updatedAt`。创建并发版本为0，更新每次递增；`expectedVersion` 是必填的非负JSON整数。过期并发版本或版本溢出返回409 / `PROTOTYPE_HUB_ELEMENT_DESCRIPTION_CONFLICT`，客户端保留草稿并显式重读。缺失或不在固定范围内返回404 / `PROTOTYPE_HUB_ELEMENT_DESCRIPTION_NOT_FOUND`；字段验证400，未登录401，菜单/角色不足403。

所有写入使用1–128个可打印非空白ASCII字符的 `clientRequestId`。同账号/动作/固定页的原键与完整规范化输入精确重放，不新建、不重复递增；在同一账号/动作/固定页面范围内，同键改变文本、几何、对象或并发版本返回409 / `PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT`。网络结果未知时保留原键和完整payload，由用户显式同键恢复，不把取消HTTP当作回滚。更新/创建键若对应说明已被删除则冲突，不复活记录；成功删除键可重放true，但仍须满足当前EDIT和固定范围授权。删除只移除当前说明，回执保留至版本永久清理。

## 固定修订交付说明书

内部成员可从固定修订的「页面资源」打开会话编辑器，显式选择真实页面及来源，整理标题、前言和每页普通文本，再导出同一草稿。入口不保存文档，不创建审批、回执或历史。菜单query与当前项目READ取交集；项目只读成员也可在当前会话编辑并导出。分享和guest没有入口。

接口根路径为 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/delivery-document`：

| 方法与相对路径 | 行为 |
|---|---|
| `POST /_assemble` | 核对真实范围与来源版本，返回可编辑正文、真实页面名称/路径及每页来源指纹 |
| `POST /_export/markdown` | 复核来源后下载 `delivery-document.zip`，内含 `说明书.md` 及相对 `images/` 文件 |
| `POST /_export/html` | 复核来源后下载单文件 `delivery-document.html`，PNG/JPEG以有界data URI内嵌 |

组装体为 `{locale:'zh'|'en',title,introduction,pages:[{pageId,descriptions:[{id,expectedVersion}],materials:[{id,expectedVersion,includeText}],images:[{id,expectedVersion,caption}],checks:[{id,expectedVersion}]}]}`。页面必须是该固定清单中的非目录HTML页面；一个真实HTML页可以同时包含子页。页面与来源顺序以请求为准。各列表默认空，禁止同页同类重复ID。F13资料属于修订，必须由成员显式关联页面，不按文件名推断。`includeText:true` 只引用已经READY的正文，不触发提取；来源地址只作普通文本，不抓取远端。图片仅支持该修订中用户上传的PNG/JPEG原始图片，不把PDF派生预览或原型自动截图当作来源。checks只引用现有人工视口自测，不产生自动验收或审批结论。

响应为 `{projectId,versionId,revisionId,locale,title,introduction,pages:[{pageId,name,path,body,sourceFingerprint,descriptions,materials,images,checks}]}`。导出体同组装体，但每页必须携带编辑后的 `body` 和组装时的 `sourceFingerprint`。来源指纹绑定真实固定范围、来源内容、版本及F13提取元数据；修改来源选择、includeText或caption后须明确重新组装。重排或移除页面时，保留页的正文和指纹按pageId保持，不按下标迁移。服务端不接受客户端页面名称、文件路径或来源正文冒充真实来源。

限制：1–50个页面，说明/资料/人工记录引用合计至多200次，图片引用至多10次；标题1–120字符，前言至多4000字符，每页正文至多20000字符，图片注释至多500字符。所有普通文本UTF-8合计至多1MiB，图片原始字节合计至多15MiB；同源多次引用分别计数。超限明确拒绝，不截断。HTTP单字段格式、长度或必填校验沿既有DTO机制返回400；跨字段引用总量、UTF-8总量、真实图片及服务端组装正文超限返回413 `PROTOTYPE_HUB_DELIVERY_DOCUMENT_LIMIT`。无效或重复选择返回400 `PROTOTYPE_HUB_DELIVERY_DOCUMENT_INVALID`。被引用来源删除、范围不符、版本或指纹变化、READY正文不可用时返回409 `PROTOTYPE_HUB_DELIVERY_DOCUMENT_SOURCE_CHANGED`，客户端保留草稿供显式重读/重新组装。

导出在文件处理完成后再次核对活跃账号、当前query权限、项目成员与软删除状态、真实来源指纹。下载为private no-store、nosniff附件。Markdown不解释用户HTML/链接语法；HTML只含转义文字与离线图片，并用严格CSP禁止脚本、远端资源、frame和表单提交。不执行原型、不提取DOM、不自动截图，不提供PDF/DOCX、模板或持久化文档管理。

## 固定修订正式批准与发布

内部入口固定为 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/approval`，不会解析或移动“当前修订”指针。GET 返回当前状态；POST `/_act` 执行显式动作；POST `/_history` 在同一固定范围内按决策序号倒序做数据库计数与分页。读取需要版本 `query` 与当前项目 READ，写入需要版本 `save` 与当前项目 EDIT；当前所有者、编辑成员及既有有效管理员例外沿用项目权限，查看成员只读。访客不能使用内部动作。

动作请求只有 `{action,expectedVersion,clientRequestId,note}`。action 严格为 `approve/revoke/publish/withdraw`，expectedVersion 为必填0–9007199254740991的JSON整数，拒绝小数、字符串、布尔或溢出。clientRequestId 为1–128个非空白可打印ASCII字符，note 可省略/null（规范为空串），最多2000字符，保留换行并只按普通文本处理。拒绝未知属性及非字符串文本，不接受调用者注入的身份、项目、摘要、时间或URL。历史请求为 `{pageIndex:0,pageSize:20}`，页号范围0–10000，每页1–100；两者必须为JSON整数。

初始状态为 `{configVersion:0,approved:false,published:false,approval:null,publication:null}`。approve 只能批准尚未批准的修订；publish 只能发布已批准且尚未发布的修订；withdraw 撤下发布并保留批准；revoke 撤销批准且同时使当前发布失效。每次新成功动作增加一个序号和一条不可变历史。重复新键、非法状态转换、陈旧CAS或序号超限返回409 `PROTOTYPE_HUB_APPROVAL_CONFLICT`，客户端保留备注并明确刷新。浏览、上传完成、线程解决和页面人工交付状态都不会自动批准或发布。

状态返回 `{projectId,versionId,revisionId,configVersion,approved,published,approval,publication,revision}`。approval/publication 为当前有效决策摘要 `{id,action,actorId,actorName,createTime,note}` 或null；revision 为原不可变快照的 `{versionName,description,entryFile,manifestSha256,fileCount,totalBytes,createTime}`，不返回存储路径或完整清单。历史返回标准 PagerResult，每条包含 `id/projectId/versionId/revisionId/configVersion/action/approved/published/approvalId/publicationId/actorId/actorName/createTime/note`。历史发布可结合响应的同一修订摘要与显式固定修订预览查看，不跟随新修订。

未知提交结果须保留原键、固定范围和完整输入，由用户显式重试原动作；HTTP取消不表示事务回滚。相同账号/固定修订/原键与规范化输入重放，先重新核验当前账号、动作及项目权限，再返回**当前**状态，不新增历史、不复活旧发布。JSON属性顺序不参与指纹，null和省略备注都规范为空串；备注其他字符保持原样。同键改变动作、CAS或备注返回既有409 `PROTOTYPE_HUB_IDEMPOTENCY_CONFLICT`。普通字段约束为400 `BAD_REQUEST`，JSON类型/未知字段沿WebFlux为400 `HTTP_400`，其他授权/不存在错误沿原项目和修订接口规则。

公开只读入口是 POST `/prototype-hub/public/shares/{token}/approval/context`，严格请求 `{revisionId,accessKey}`，逐次复用现有分享固定快照读取授权，重验链接启用/撤销/到期、授权代次、密码验证所得凭据、项目/版本/修订归属。关闭反馈或没有访客身份时仍可按分享读取权查询；不创建身份、Cookie或其他行。响应只有 `{revisionId,approved,published,approvedAt,publishedAt}`，无效时间为null，不含作者、备注、内部范围或历史。无公开写入口，凭据不得放进URL、原型iframe或浏览器持久存储。

发布仅是平台内对已存在固定内容的正式标记，不部署、不生成公开链接、不改变访问权限、配额、逻辑版本数或原型文件。不主动延长保留期：软删后按原权限不可读，保留期内恢复带回原记录；版本永久清理时历史与回执同图清理，不暗中切到最新修订。

## 固定修订任务演示脚本

脚本入口为 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/demo-scripts`。它记录演示目标、前置条件、人工重置指引及有序页面讲解；用户显式切换步骤，脚本不执行代码、点击、输入、计时、业务重置或批准/发布。固定修订被替换后，旧脚本仍只属于原修订，不复制到新修订。

| 请求 | 输入与结果 |
| --- | --- |
| `POST /_query` | `{pageIndex?:0,pageSize?:20}`，页号0–10000、每页1–100；创建时间倒序、ID升序，数据库同条件计数/分页；摘要恰为 `id/projectId/versionId/revisionId/title/shareEnabled/configVersion/createdAt/updatedAt`，SQL不读取正文或步骤 |
| `GET /{id}` | 精确范围完整脚本；在摘要九字段之外返回 `objective/prerequisites/resetNote/steps`，可用于显式冲突刷新 |
| `POST` | 完整字段与 `clientRequestId`；返回完整当前脚本，初始 `configVersion:0` |
| `PUT /{id}` | 完整字段、`expectedVersion`、`clientRequestId`；CAS完整替换，版本递增 |
| `POST /{id}/_delete` | `{expectedVersion,clientRequestId}`；删除成功返回true，回执保留至所属版本永久清理 |

读取要求版本 `query` 与当前项目 READ；全部写入（包括删除）要求版本 `save` 与项目 EDIT。仅有save动作的当前编辑者可以保存而不能调用GET/query。现有项目权限服务拥有范围校验，不新增全局菜单动作或资产权限类型。分享凭据不能调用内部入口；外项目/已撤成员范围隐藏为404，当前查看者写入为403。

字段 `title` 必填非空、最长120；`objective` 必填、最长2000。可选 `prerequisites/resetNote` 最长2000，省略/null规范为空串。步骤是1–50个非null对象的有序数组，每项只有 `{id,pageId,narration}`：id为 `[A-Za-z0-9_-]{1,64}`，脚本内唯一，重排时保留；pageId为最长128的真实非目录清单页面标识，包括可打开且有子节点的父页。同页可以用不同步骤ID重复访问；可选讲解最长2000，省略/null为空串。无额外order字段。所有文本均作为普通文字，拒绝NUL；必填文本也拒绝仅Unicode分隔符/BOM的内容。字符串/布尔/整数拒绝隐式强制转换，顶层及步骤未知字段拒绝。分页与CAS只接收精确JSON整数；CAS范围0–9007199254740991，最大值不可再递增。

`shareEnabled` 为严格非null布尔值，创建或完整替换时省略均为false。编辑者显式设为true，表示将目标、前置条件、重置指引和每步讲解的**全部正文**开放给现有同修订分享读者；没有隐藏内部子段，也不会创建链接、授予新权限、通知或建立访客身份。关闭只影响后续读取，不能收回访客已经读到的文字。

公开只读入口为 `/prototype-hub/public/shares/{token}/demo-scripts`：`POST /_query` 请求 `{revisionId,accessKey,pageIndex?,pageSize?}`，返回已开放脚本的PagerResult，每条恰为 `{id,revisionId,title}`；`POST /{id}/context` 请求 `{revisionId,accessKey}`，恰返回 `{id,revisionId,title,objective,prerequisites,resetNote,steps}`。每次新读取沿现有分享精确快照授权验证，并在数据库计数/分页/详情前加同范围及shareEnabled条件。fixed与已解析精确修订的latest授权均可读，不重新跟随current；密码、过期、暂停、撤销规则保持既有分享语义，与评论开关或批准状态无关。无公开写入接口、平台认证头、guest/session/访问量写入，也不返回actor、CAS、回执、存储路径、完整清单或凭据。

写入请求键是1–128个可打印ASCII非空白字符。请求指纹包含固定范围、目标、CAS、规范化正文/布尔值及有序步骤三元组。未知结果必须以原键和原完整payload显式重试；abort不代表已回滚。相同原键返回当前脚本，旧开放请求不能重新开启后来关闭的脚本；改payload复用原键或过期CAS为409。已删除脚本的旧创建/更新键为409，不复活记录；原删除键可在重验当前身份与范围后返回true。正常成员功能不依赖批准。

## 固定修订页面关系与追踪

内部入口 `B=/prototype-hub/versions/{versionId}/revisions/{revisionId}/page-traceability`。读要求当前有效成员的 `prototype-hub-version.query ∩ 项目READ`，写要求 `save ∩ EDIT`；分享、预览capability及访客不授权访问。页面均为同一固定修订的真实内容页，允许内容页带子页；不自动跳当前修订，不修改HTML。

| 方法/后缀 | 输入与结果 |
| --- | --- |
| POST `/relations/_query` | 可选pageId、direction(all/incoming/outgoing)、keyword(名称字面包含)及分页；返回数据库分页Relation。省略pageId查该固定修订。 |
| GET `/relations/{id}` | 读取精确范围连线。 |
| POST `/relations`；PUT `/relations/{id}` | fromPageId、toPageId、label(必填≤120)、note(≤2000)、clientRequestId；PUT另带expectedVersion。两端不同，可有多条同端点人工命名关系。 |
| POST `/relations/{id}/_delete` | expectedVersion、clientRequestId，返回true。 |
| GET/PUT `/pages/{pageId}/context` | PUT完整替换entry、references及expectedVersion/clientRequestId；最多40项唯一(kind,id)。未保存version=-1，清空后仍保留行及版本。 |
| POST `/entries/_query` | `{data,total,pageIndex,pageSize,entryPageIds}`；data分页读取人工entry=true的pageId/configVersion/updatedAt，entryPageIds为当前授权固定manifest内的完整入口ID集合，不受分页限制，不改变HTML入口。 |
| POST `/pages/{pageId}/sources/_query` | kind及分页；返回kind/id/title/configVersion候选。 |
| GET `/pages/{pageId}/sources/{kind}/{id}` | 精确授权纯文本title/configVersion/fields；缺失404，不获取外部网址。 |
| POST `/pages/{pageId}/decisions/_query`；GET `/pages/{pageId}/decisions/{id}` | 分页或精确读取人工决策。 |
| POST `/pages/{pageId}/decisions`；PUT `/pages/{pageId}/decisions/{id}` | title(必填≤120)、decision/rationale(必填各≤2000)、clientRequestId；PUT另带expectedVersion。作者及时间由服务端设置。 |
| POST `/pages/{pageId}/decisions/{id}/_delete` | expectedVersion、clientRequestId，返回true。 |

分页pageIndex为0～10000、pageSize为1～100，沿createdAt/id稳定排序；入口按updatedAt/id排序。关系图只画本次返回的最多100条边，保留可访问列表，不提供全包无界图。Relation含id/projectId/versionId/revisionId/fromPageId/toPageId/label/note/configVersion/createdAt/updatedAt。Decision保留固定范围及并发时间字段，另含pageId/title/decision/rationale/authorId/updatedBy；人工决策不是正式批准或发布。

引用为`{kind,id,expectedVersion}`，kind仅work-item/material/description/check；工作项、说明、验收须同页，资料须同修订且手工挂页。Context含固定范围/pageId/entry/references/configVersion/createdAt/updatedAt；每项引用另有status(current/changed/missing)、currentVersion及当前授权title，缺失均为null。新添/改绑须匹配来源当前版本；既存指针允许保留changed/missing并继续独立编辑，需手工重连或移除。不自动重绑、不阻止原来源删除、不还原旧来源正文。

写入在当前用户→项目→版本锁内重验身份/权限，CAS与回执原子提交。clientRequestId为1～128可打印ASCII；未知结果以原键及完全相同输入重试，返回当前记录，已删除记录不能被旧键复活；同键异参沿既有幂等冲突。严格拒绝未知字段、错误标量、NUL和非法安全整数。`PROTOTYPE_HUB_PAGE_TRACE_CONFLICT`为409 CAS冲突，`PROTOTYPE_HUB_PAGE_TRACE_SOURCE_CHANGED`为409来源版本不匹配，`PROTOTYPE_HUB_PAGE_TRACE_INVALID`为400非法关系/引用，其他沿既有404/权限错误。

## 固定修订 DTCG 规范包

成员入口为 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/design-token-packages`，固定已有修订。读取要求版本菜单query与项目READ交集，校验/导入/维护/移除要求save与项目EDIT交集；无分享或访客入口，不产生新逻辑版本。

| 方法与路径后缀 | 输入 | 结果 |
| --- | --- | --- |
| `POST /_validate` | multipart `file` | 权威文档报告；不保存文件、包或回执 |
| `POST /_import` | multipart `file`、可选四source字段、`allowInvalid`文本true/false，必需`Idempotency-Key` | `{id,status:"current"或"missing",package:当前包或null}` |
| `POST /_query` | `{pageIndex?,pageSize?}` | 真DB分页，`createdAt DESC,id ASC`；0–10000/1–100，默认0/20 |
| `GET /{id}` | 无 | 文件名/大小/hash、标准/校验器版本、报告、来源、审计和CAS字段 |
| `POST /{id}/_document` | `{inputs?:字符串映射}` | 完整有界分组/token/引用投影，前端包内筛选和分页 |
| `GET /{id}/content` | 无 | 原字节JSON附件 |
| `PUT /{id}` | 四source字段及`expectedVersion/clientRequestId` | 来源CAS维护，原文件不变 |
| `POST /{id}/_delete` | `{expectedVersion,clientRequestId}` | true，删包并持久排队清理文件 |

支持DTCG2025.10 Format/Color全部标准13种token类型，或`version:"2025.10"`的单文件bundled Resolver。sources可内联或同文档RFC6901引用（含显式$defs）；读取实际sets/modifier contexts/defaults，按resolutionOrder覆盖完整token后解析别名。支持组$type/$root/$extends、花括号别名和JSON Pointer属性引用。扩展仅文本保留，不抓外部/本机文件、推断工具私有主题或从HTML恢复tokens。

UTF-8原文件1–1048576字节，BOM允许并保留；JSON深度32、5000token、引用链64、展开节点100000、完整上下文组合16、投影4MiB、诊断128条；每固定修订100包是资源边界，不是付费额度。非法编码/语法/重复键/根非object或资源超限拒绝导入。语义错误含code/severity/pointer/message，只有显式allowInvalid=true才可存储用于检查，存储不将其标为有效。预检和导入共用服务端解析器；被后续来源完整替换的字面值不独立验证，不表示每份原始来源均通过单独认证。

Package.valid/report.valid针对支持范围内所有上下文组合按resolutionOrder合并后的有效结果，小报告仅含valid/issues/truncated/inputs。`_document`省略或null inputs返回已声明默认或首个实际上下文的初始浏览选择及实际inputs；首个选择不是文件声明的default。显式inputs（含空object）严格核必需/未知modifier及字符串context，返回当前选择的有效性。token含path分段、pointer、声明/解析值、有效类型、说明/扩展和引用目标；未解析值为null。不执行上传内容或注入CSS。

导入指纹涵盖actor、精确范围、键、原hash、文件名、来源和allowInvalid。原键原payload重试返回该包current或后来删除的missing，不重建；异payload同键409。来源CAS与回执同事务，冲突不覆盖；删除原键重放仍true。锁序账号→项目→版本，锁内重授权；文件I/O/hash/解析在锁外FileWork，未知事务结果保留候选。来源沿现有资料字段及安全HTTP(S)边界，服务器不请求URL。

下载核当前READ、安全路径/no-follow普通文件、长度和hash后，再核权限和同包归属，返回application/octet-stream、安全UTF-8附件名、private/no-store、nosniff及sandbox CSP。空白/键顺序/BOM/未知扩展不重序列化；原样导出不表示已脱敏。

## 固定页面组件代码映射卡

成员在固定修订的真实非目录页面维护人工代码卡，包括有子节点的可打开父页；不识别DOM组件、不迁移修订、不读取路径或抓取私库、不执行代码。基础路径为 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/pages/{pageId}/code-mappings`。读取/导出要求当前 `prototype-hub-version.query ∩ 项目READ`，写入/导入要求 `save ∩ EDIT`；每次及原键重放重新核验当前身份/范围。无访客、分享或匿名入口。

| 方法与路径后缀 | 请求 | 结果 |
| --- | --- | --- |
| `POST /_query` | `{keyword?,pageIndex?,pageSize?}` | `{data,total,pageIndex,pageSize}`，按alias字面包含在数据库COUNT/分页，`createdAt DESC,id ASC` |
| `GET /{id}` | 无body | 当前完整卡，同范围不存在404 |
| `POST` | 七文本字段、`description`、`clientRequestId` | 新卡，configVersion=0 |
| `PUT /{id}` | 创建字段及`expectedVersion` | 七文本与说明指针完整替换，CAS+1 |
| `POST /{id}/_delete` | `{expectedVersion,clientRequestId}` | `true`，只删本卡，不改F27或代码文件 |
| `POST /_export` | `{ids}`，同页唯一1–50项，保留选择顺序 | 原始UTF-8 JSON附件 |
| `POST /_import` | 卡包format/schemaVersion、`cards`及`clientRequestId` | `{items:[{id,status,card}]}`，一次事务只新增 |

七文本字段全部必须是JSON字符串：`alias`（非空白1–120）、`repositoryPath`（非空白1–2048）、`repositoryUrl/documentationUrl`（0–2048）、`snippet`（0–16000）、`framework/frameworkVersion`（各0–120）。可选内容用空串；长度按Java/JavaScript UTF-16单元，拒NUL，不隐式trim。片段原样保存换行缩进，仅展示/复制普通文本；路径不当文件操作或IDE协议。非空链接仅严格http(s)、有合法主机/端口，无凭据、控制字符、空白或反斜线混淆，服务器不请求链接。

`description`明确为null或仅`{id,expectedVersion}`，最多关联一条同页F27。新关联在锁内校验来源/版本；原指针可保留changed/missing而编辑独立卡正文，确认当前、重绑或清空须用户显式提交。读返回指针及`status:current|changed|missing`、`currentVersion/title`（缺失时null）；不返回说明正文或anchor，按既有固定页说明GET查看/定位。来源更新/删除不删代码卡，不从其他页找同ID标题。

所有请求及嵌套对象严格字段白名单，标量不强制转换。分页默认0/20、范围0–10000/1–50；keyword≤120。CAS和来源版本为JSON整数0–9007199254740991，最大值不可再递增。`clientRequestId`必填、1–128个非空白可打印ASCII。写入沿账号→项目→版本锁序，锁内重授权；CAS与持久回执同事务。原键异payload409，原创建/更新键返回当前卡、已删卡409而不复活；删除重放仍true。

可迁移文件仅`{format:"prototype-hub-code-mapping-cards",schemaVersion:1,cards:[七文本字段]}`，1–50张、紧凑JSON UTF-8≤1048576字节；超限413不截断。导出任一卡不存在/跨范围整次404；不含内部卡/项目/版本/修订/页/F27标识、时间、作者、回执、anchor或说明正文。选出的路径/片段/链接仍可能含私有内容，不表示已脱敏。附件固定`code-mapping-cards.json`，`application/json;charset=UTF-8`、`Cache-Control:private,no-store`、`X-Content-Type-Options:nosniff`。

导入先在当前页本地预览文件/粘贴JSON并逐字段校验，未知格式/字段/错误标量均拒绝。文件原字节0<size≤1MiB；提交的typed JSON请求在每卡七文本外明确加`description:null|指针`，仅从目标页重新选择关联，不从文件迁移内部ID。服务器重验1–50张及可迁移文本投影的UTF-8预算；不声称校验从未收到的原文件空白字节。任一卡非法、来源变动或撤权，整批卡及回执0写入；没有覆盖、别名去重或部分成功。

首次导入结果顺序对应输入卡；原键重试仅返回该请求派生卡的当前状态：仍存在为`status:current,card:当前卡`，后来已删为`status:missing,card:null`。此status只代表卡存在，与description.status独立；不会返回当前页其他卡或重建已删卡。明确以新key重新导入会新增一批；未知结果必须冻结原payload/key精确重试。

格式/字段错误400；精确页面/卡/新说明不存在404；CAS冲突`PROTOTYPE_HUB_CODE_MAPPING_CONFLICT`、新来源变化`PROTOTYPE_HUB_CODE_MAPPING_DESCRIPTION_CHANGED`及幂等冲突409；文本包超限`PROTOTYPE_HUB_CODE_MAPPING_TOO_LARGE`为413。客户端保留同身份草稿，显式重读/比较再决定，不能自动确认来源或覆盖服务端。

## 固定修订基本可用性研究

研究是人工任务、短问卷与受试者自报，不采集操作轨迹或耗时，不把打开页面当完成。成员入口 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/usability-studies` 固定已有修订；读取要求菜单query与项目READ交集，定义维护、开放、关闭及删除要求save与EDIT交集。

| 方法与路径后缀 | 请求 / 结果 |
| --- | --- |
| `POST /_query`；`GET /{id}` | 研究摘要真DB分页；读取完整研究 |
| `POST`；`PUT /{id}` | title/introduction/consentText/tasks/questions及clientRequestId；更新另带expectedVersion，仅草稿可改 |
| `POST /{id}/_open`；`/_close`；`/_delete` | expectedVersion/clientRequestId；开放、关闭返回当前研究，删除返回true |
| `POST /{id}/responses/_query`；`GET /{id}/responses/{responseId}` | 仅已提交答卷；分页或精确读取，无guest/share/身份等级/时间字段 |
| `GET /{id}/summary`；`GET /{id}/summary.csv` | 全部已提交且未撤回答卷的结构化汇总；JSON或UTF-8 CSV附件 |

每修订最多10个研究，每研究最多200条参与记录（含撤回），不是独立收费额度。分页默认0/20，pageIndex为0–10000，pageSize为1–100，按updatedAt/id稳定排序。研究由draft首次开放为open时永久冻结定义及contentVersion，关闭为closed后不能重开；configVersion只用于当前并发控制。删除研究及其答卷同事务完成，不删除原型、演示脚本或其他资料。

title必填≤120，introduction≤4000，consentText必填≤4000。tasks最多12项、每项最多12步且总计48步：id为1–64位字母数字/下划线/连字符，title必填≤120，objective/prerequisites/resetNote各≤2000；steps沿现有`{id,pageId,narration}`，只引用该修订真实非目录页。可由成员明确复制现有演示脚本的普通内容，副本独立，不保存来源指针、不改变原脚本公开状态或自动同步。questions最多8项：id、必填prompt≤500、type(singleChoice/rating/text)、required、options；选择项2–8个唯一`{id,label}`且label必填≤200，评分固定1–5，其余类型options为空数组。序列化定义≤128KiB，全部作为普通文本处理。

受试入口 `/prototype-hub/public/shares/{token}/review/usability-studies` 复用原分享策略、精确已解析修订及F22访客身份。必须启用reviewEnabled；评论关闭不阻断研究，研究也不授权评论。latest分享只能访问当前grant明确解析的精确修订。无独立OTP、邀请或自动发送；身份验证不等于研究同意。

所有公开POST均携带revisionId/accessKey并检查Origin；写操作另验现有HttpOnly review cookie及X-Review-CSRF，cookie路径保持`/review`，凭据不进入URL或原型iframe。

| 公开POST后缀 | 请求 / 结果 |
| --- | --- |
| `/_query` | 分页，返回已开放/关闭研究的id/title/state |
| `/{id}/context` | 返回study和本人participation或null；读取不自动创建参与行 |
| `/{id}/consent` | contentVersion、agreed:true、clientRequestId；明确同意后创建本人参与 |
| `/{id}/progress`；`/{id}/submit` | contentVersion/expectedVersion/clientRequestId、taskAnswers/answers/feedback；手动保存或明确最终提交 |
| `/{id}/withdraw` | contentVersion/expectedVersion/clientRequestId；清除本人所有答案及反馈，关闭后仍可撤回 |

taskAnswers为唯一`{taskId,outcome:completed|not_completed|skipped,feedback}`；answers为唯一`{questionId,optionId?|rating?|text?}`且值匹配题型。反馈/文本各≤2000，总答案≤64KiB。草稿可不完整；提交必须覆盖全部任务及必填题，之后不可修改。一次参与绑定研究、分享、稳定guest与验证等级，不能据此声称独立人数；不同身份不能看到他人答卷。撤回保留最少同意/身份状态，答案数组及反馈清空、排除汇总，不能用旧键或重复同意重新参加。

公开写入返回`{status:"current"|"missing",participation:OwnResponse|null}`；本人答卷只含id/contentVersion/status/configVersion/taskAnswers/answers/feedback。当前访客身份与分享范围每次重验，成员结果只含已提交内容，不提供草稿读取。公开study仅含id/title/introduction/consentText/tasks/questions/state/contentVersion。

写入沿当前账号或访客授权、项目、版本及研究范围串行重验；CAS与持久版本回执同事务。clientRequestId和expectedVersion沿现有严格标量/安全整数规则；未知结果必须冻结原键和完整原payload重试。原键返回当前或已删除missing，不能回写旧内容或复活撤回/删除记录；同键异参409。

汇总显式白名单为submittedCount、任务title及completed/notCompleted/skipped/missing、选择/评分题prompt/type/answered/missing及选项label/count、excludedTextQuestionCount。完整有界提交集计算，超过200行失败而不截断。JSON与CSV均不含身份、逐人编号、时间戳、参与自由文本或内部范围ID；固定人工题目/选项允许导出，数量是提交数。CSV逐单元转义并防公式注入，private/no-store，不构成匿名化自由文本导出。自由反馈只在当前项目成员权限内查看。

## 固定修订私有视频说明

成员入口 `/prototype-hub/versions/{versionId}/revisions/{revisionId}/videos` 固定已有修订，读取要求版本菜单query与当前项目READ交集；上传、配置、字幕和移除要求save与EDIT交集。无分享或访客入口，不产生新逻辑版本，新修订不继承旧视频。

| 方法与相对路径 | 输入 | 输出 |
| --- | --- | --- |
| `POST /_query` | `{pageIndex:0,pageSize:20}`，页号0–10000，每页1–100，精确JSON整数 | 数据库COUNT与固定createdAt降序/id升序的PagerResult |
| `GET /{id}` | — | Video |
| `POST /` | multipart `file,title,description?,rightsConfirmed`，后者必须显式`true`，必填`Idempotency-Key` | Mutation |
| `PUT /{id}` | `{expectedVersion,clientRequestId,title,description?,points}` | Mutation |
| `POST /{id}/_delete` | `{expectedVersion,clientRequestId}` | Mutation，成功为missing |
| `GET /{id}/content` | — | 当前授权且哈希校验的MP4原字节 |
| `POST /{id}/caption` | multipart `file,language,label?,expectedVersion`，必填`Idempotency-Key` | Mutation |
| `POST /{id}/caption/_delete` | `{expectedVersion,clientRequestId}` | Mutation |
| `GET /{id}/caption/content` | — | 当前授权且哈希校验的WebVTT原字节 |

Video恰为 `{id,projectId,versionId,revisionId,title,description,fileName,fileSize,sha256,durationMs,points,caption,configVersion,createdAt,updatedAt}`。无字幕时caption为null，否则恰为 `{fileName,fileSize,sha256,language,label}`；不返回文件路径、作者或请求键。Mutation统一为 `{id,outcome:'current'|'missing',current:Video|null}`。下载使用`private, no-store`、`nosniff`和安全原文件名attachment；不得在媒体URL、iframe或查询参数中放登录令牌。文件完整性I/O前后都重验当前读取权及同一文件归属，不能凭旧读取结果访问已移除或被替换的字幕。

MP4原字节不可替换：单文件不超过100 MiB，权威声明时长大于0且不超过24小时；服务端检查ISO BMFF容器结构、自包含H.264视频/AAC音频元数据，明确拒绝分片、外部引用、无效和不支持的容器。此检查不等于完整解码或恶意软件扫描，具体浏览器仍需实际播放。每修订最多10个视频、原视频总量最多500 MiB，在当前项目/版本锁内检查；字幕不计入原视频字节边界。

标题为1–120字符的非空普通文字，说明最多4000；拒绝NUL。points是最多100项的完整替换数组，每项恰为 `{id,timeMs,title,notes,pageId?}`：id为视频内唯一的`[A-Za-z0-9_-]{1,64}`，timeMs是非负JSON整数且严格小于权威durationMs；标题1–120、notes最多4000且省略/null规范为空串。pageId只能显式关联同固定修订的真实非目录HTML页，可打开的父页即使有children也有效，不按文件名猜测。返回按timeMs/id排序；包含标题、说明和时间点的配置编码不得超过128 KiB。

字幕仅允许一个不超过1 MiB的严格UTF-8 `.vtt` 原文件，最多5000条有序且处于视频时长内的cue，每条普通文本最多2000字符；禁止标记、STYLE、REGION和远端URL。language为最长80的有界BCP47式标签，label最多80；浏览器对字幕的实际支持需单独验证。替换字幕保存新不可变文件，移除字幕保留视频与时间点，旧文件在同一事务登记清理。

expectedVersion是0–9007199254740991的精确JSON整数，multipart使用等价十进制字符串；配置与字幕共用同一configVersion，修改成功加1，最大值不可再递增。JSON拒绝未知属性和文本/数值隐式转换。请求键为1–128个可打印非空白ASCII字符。指纹覆盖动作、固定范围、目标、CAS、完整规范化元数据/时间点及原文件名称/大小/SHA-256；同键不同输入返回409。所有成功原键重放仍须当前EDIT，返回当前持久状态；后来被移除的视频返回missing，不恢复旧配置或重新创建视频。未知结果保留原键、完整输入及原File，用户显式同键恢复；HTTP取消不代表事务回滚。权限或范围变化应清理待恢复的敏感状态与blob。


## 中性固定快照物化服务

基础模块提供进程内 `PrototypeUploadService.createFromSnapshot` / `replaceFromSnapshot`，供已授权可选模块复制固定原型包；没有新增公开HTTP路由。调用方拥有其菜单/权益策略，服务继续核当前项目/版本范围和创建容量。复制只接受服务端固定版本/修订及预期manifest摘要，不接受任意文件路径、共享rid或共享存储。原manifest/entry和文件字节保持，产生目标自有新rid及独占目录，不复制批注、人工资料或批准。

物化沿原上传的FileWork、候选usingWhen、短事务/回执、创建计额、替换CAS及取消/未知事务清理。beforePersist可在短事务内取得前置权限锁并重验业务意图，afterPersist与目标版本/修订/成功回执同事务提交；回调不能执行文件/网络I/O或包外层长事务。已有ZIP上传及替换接口语义不变；物化不重新解压/注入HTML/选择入口，也不伪造上传原ZIP来源声明。

### Optional project content providers

Projects expose immutable `projectType` (`prototype` by default for old data/clients). The authenticated project query endpoint `GET /prototype-hub/projects/_types` reports provider availability within the caller’s project query permissions. Creating an unavailable type is rejected. Existing multipart version endpoints delegate non-prototype content to an installed `PrototypeContentProvider` after project authorization, keeping the same capacity, receipt and immutable-revision lifecycle. Providers run bounded file work outside database locks.

`GET /prototype-hub/projects`, `POST /prototype-hub/projects/_query` and `POST /prototype-hub/projects/_deleted/_query` accept an optional `projectType` query parameter. The server applies it within the authorized scope before counting and paging. Omitting it combines the authorized types. Filtering by `prototype` includes legacy null types. All retained project types share the installation project limit. Each project has the same logical version limit. Replacing an existing version keeps its slot.

Providers may restrict writes to snapshots prepared by the extension. A matching filename alone does not authorize an upload. The original package copy, migration and prototype-source APIs remain limited to their existing project formats. Removing a provider preserves the stored project type, existing revisions and capacity usage.

Share create/update responses additionally expose `allowDownload`; missing historical values deny optional public exports. Metadata updates that omit the field retain its existing value. `PublicShareResponse.projectType` allows a separately installed frontend viewer to route after the normal password grant; optional export endpoints must validate `requireRevisionDownloadAccess` on every request. This flag does not grant guests access to existing internal asset endpoints.


## 可授权功能目录与内部预览续期

- `GET /prototype-hub/license/features`：仍要求安装与凭证管理的 `query` 动作及当前有效 ADMIN。标准响应的 `result` 为 `{schemaVersion:1,moduleAvailable,features:[{id,name,nameEn,legacyIds}]}`。目录由实际可选模块声明，不表示已获授权益；未安装模块时返回 `moduleAvailable=false` 和空数组。基础包不内置商业功能清单。
- `POST /prototype-hub/versions/{id}/revisions/{rid}/preview-session/_renew`：JSON body 为 `{token}`，token 是当前 `runtimeBaseUrl` 最后一个路径段的64位小写十六进制短期凭据。沿版本 `query` 与当前项目 READ，且只允许原会话本人续期。返回原 `PreviewSessionResponse`，运行基础地址和入口地址保持不变，只有 `expiresAt` 更新为服务器当前时间加五分钟。

续期在用户、项目锁内重新读取当前身份、成员授权代次、固定修订及存储绑定，拒绝已到期、被清理、撤权、停用、父资源删除或其他用户的会话。逻辑版本的 current 指针变化不改变该固定修订。资源读取继续逐次授权；续期不把平台登录令牌交给上传原型，不修改公开分享的独立有效期。短期凭据仅存摘要，不记录续期请求正文。
