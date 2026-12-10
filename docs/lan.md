# 局域网访问、鉴权与故障判断

核验日期：2026-10-21。参考基线：已发布 F10 `087724c`；核验当前 build190 工作树的 LAN 配置、监听和鉴权代码。本文不记录本轮手机或网络实测。

F12补充：同代进程身份后来转为UNKNOWN时，最终发布门禁会拒绝晚到的LAN cookie；已有该代鉴权、监听和连接也会按generation撤销，保活检查不能凭旧cookie重开。旧代的晚到核验不能撤销新代连接。该收敛不发送Web进程信号、不解除未知退出屏障，也不清理用户数据。

## 开启和撤销

“配置 → 允许局域网访问”默认关闭。保存开启后，当前 Web 必须已完成本次实际端口的鉴权；应用才使用该后端建立 LAN 代理并显示带 token 的访问链接。Android API37起还需本地网络权限，较低系统不申请该新权限。系统许可失败不会被 DSHA 开关覆盖。

只将应用当前显示的链接交给需要访问的可信浏览器。固定 3080 修订（sig/portas）：当前应用与本机后端**同号 3080**，按每个 LAN 地址单绑——Wi-Fi（如 `192.168.1.5:3080`）与 Tailscale（如 `100.x:3080`）同时监听，永不用与后端冲突的 `0.0.0.0:3080` 通配，**永不占用回环 `127.0.0.1:3080`（专属本机后端，启动前/重启期间也不碰；只绑上它不算成功）**；给旧 `com.dsh.client` 保留3081，历史 3082 保留不再监听。任一地址占满只跳过该地址并记诊断，不换端口、不杀占用者；无一能绑则可见失败。后端为本轮已鉴权的 `127.0.0.1:<实际Web端口>`（固定 3080；显式 `auto` 下内部动态但用户地址恒为 3080），设备桥也不随之对外开放。升级后请从Main重新复制链接；界面及复制回调均核对本轮实际监听、端口与代次。详见[端口与网络](ports-and-networking.md)。

地址选择含 CGNAT 100.64/10：Tailscale 网卡（如 `tailscale0`）即使报 point-to-point，只要地址落在 100.64/10 即视为可达 mesh 地址并同时绑定；`InetAddress.isSiteLocalAddress` 会排除该段，故此处显式匹配。主机名永不进入绑定候选，不做 DNS 解析。

关闭开关会撤销本轮 token、关闭外部监听与对应连接；本机 DSH cookie不因撤销 LAN 被清除。重新开启或服务新一轮启动应使用新链接，不能复用截图或书签中的旧 token 链接；但已配对设备的 `dsha_pair` cookie 不属此类——它正是用来在新代次免密码换取新会话 cookie 的，90 天内有效（除非过期、改密码或关记住选项）。开关、token 存储与当前服务内存身份并非同一状态；过期的旧 token 链接不能替代本轮有效 token。

## 严格恢复后复用已经验证的鉴权

F12的宿主重建恢复先核私有记录、APK/descriptor/root及本轮进程身份，执行真实HTTP鉴权，再进行第二次内核进程核验；成功只接入同一个仍活动的Web。LAN发布复用这次严格恢复中已经验证的cookie，不重新执行token交换，不调用普通新启动的 `afterAuthenticated`，也不重放启动、迁移或业务操作。

发布前仍须核对当前generation、原始鉴权URL和实际端口；`WebLifecycleController.publishRecoveredLan`与`LanAuthBridge.publishVerified`再次核对精确快照，迟到或不匹配的结果不能绑定代理。LAN关闭时不启动监听；LAN绑定失败只记LAN诊断，不撤销已经成功的本机Web接入。cookie是该次真实鉴权结果，不是从旧存储值推断出来的新许可。严格接入未通过时仍保留UNKNOWN与原停止屏障，不借LAN可达性推断可恢复。

实现见[WebSessionRecovery](../app/src/main/java/com/deepseekharness/app/core/WebSessionRecovery.java)、[WebLifecycleController](../app/src/main/java/com/deepseekharness/app/core/WebLifecycleController.java)及[LanAuthBridge](../app/src/main/java/com/deepseekharness/app/core/LanAuthBridge.java)。本批已知修复范围见[F12记录](releases/v0.2.1-rc.2-build190-fix12-20261021.md)；最终软件/APK数量和发布状态由负责人冻结，本文不预先宣布。

## 明文与认证边界

[LanProxyService](../app/src/main/java/com/deepseekharness/app/LanProxyService.java)使用普通 HTTP，没有 TLS。流量、对话及 token可能被同网观察者看到：只应在可信网络使用，优先走可信加密隧道（如 Tailscale/WireGuard 等 VPN——本代理的 CGNAT/Tailscale 地址支持正是为此：隧道提供加密与身份，代理只做应用层鉴权）；绝不直接暴露到公网。这不是一个用于公网暴露的安全网关。平台背景与本项目边界见[安全模型](security-model.md)。

每轮生成32字节安全随机 token，链接中的精确 `token=` 或 `dsha_lan` 会话 cookie可认证。[LanAuth](../app/src/main/java/com/deepseekharness/app/LanAuth.java)做常数时间比较，不把任意自定义头作为旁路。首次有效链接返回303，签发会话 cookie；重定向保留原路径和其他查询参数，只移除LAN `token`，例如OAuth callback的code/state不应被改成根路径。会话 cookie 的寿命不能延长服务端本轮token寿命：停止监听、撤销或换代次后，旧会话 cookie 一律无效——但 `dsha_pair` 配对 cookie 不属此类，它正是用来跨代次换取新会话 cookie 的，只有过期（90 天）、改密码或关记住选项才能使其失效。

服务模式是全局加例外。主开关“允许访问网络”打开全部可用接口（Wi-Fi、VPN/组网、Ethernet、蜂窝数据/热点及将来出现的新接口，IPv4 与可用 IPv6，不限 RFC1918/CGNAT）；全局策略为“需密码”（存量默认，需密码才放行）或“所有接口免密码”（开启需显式确认；**全新安装 fork 默认即免密码**：首次引导自动打开主开关并置全局免密码，无需密码、无需配对，启动页明示“能连上本端口者皆可直接访问”，随时可关、可设密码、可按接口收紧。仅在首次引导能识别为全新安装时应用免密码默认。已有 LAN 设置原样保留；若没有明确设置，但存在既往使用迹象（已引导、API key、自定义工作目录，或包的首次安装时间与最后更新时间不同），则不自动开放。即使没有这些迹象，首次安装已超过 48 小时也不会自动开放：此时无法可靠地区分迟到的首次使用与清除过数据的安装。用户仍可手动开启）。按接口例外可设继承（默认，沿用全局——包括已明确选择的免密码）、需密码、免密码、关闭单个接口；新出现的接口自动沿用全局。策略按接受连接的 socket 本地地址执行，绝不信任客户端声明的 Host/Origin。免密码接口完全跳过 LAN 鉴权：不签发、不接受、不要求任何会话凭据，因此其上绝无可跨界到需密码接口的凭据（同级 password 接口之间共用同一 token 是有意的——要求的是同一密码）；主机校验、来源校验、后端凭据私有、无桥接保持不变；**任何策略、例外、密码或主机名改动都会重启监听并撤销全部会话**。仅当全局策略或某项接口例外要求密码时，代理才要求预先设置密码；仅开放免密码接口不需要设置密码。主开关另需一次显式版本化同意（本地记录、不备份不导入）：旧版本遗留的已开开关在补上这次同意前保持关闭，之后 toggles/restarts 保留选项。

记住设备配对是显式 opt-in（配置 → 设密码对话框勾选，默认关闭）；勾选后，每台用密码登录的设备都会被记住（新设备登录即配对，无需逐台批准），只在需密码的接口上生效。关闭时只签发浏览器会话 cookie（关闭浏览器即失效）；开启后签发 `HttpOnly; SameSite=Strict; Max-Age=43200`（12h）会话 cookie，**并**签发 `dsha_pair` 配对 cookie（`Max-Age=7776000`，90 天）：设备凭配对在 dsh 重启、停监听重开后免密码换取新会话 cookie，直至配对过期、改密码或关记住选项（这两者立即撤销全部配对）。配对实现（`LanDevicePairing`）：每设备随机 id+secret，只存 salted SHA-256（secret 永不落盘），常数时间比较，90 天过期，最多 16 台（最早创建先淘汰），撤销=改密码/关选项即清库，不进备份，不复用后端 token。后端凭据从不发给设备，设备配对也从不发给后端（重写请求时 Cookie 整组丢弃，只注入本轮 BrowserAuth）。upstream BrowserAuth 按代次签发且仅回环，不适合做 LAN 持久凭据，故沿用本代理机制。

后端 DSH token/cookie由代理在已核验的本机目标使用，不直接把3090 `X-Token`或后端凭据当作浏览器可转发凭据。请求/响应处理、WebSocket升级、分块和连接额度仍由受限HTTP处理链控制。

主机校验保持严格数字匹配：`Host` 必须精确等于接受该连接的 socket 地址与端口（如 LAN socket 上的 `192.168.1.5:3080`，IPv6 用方括号 `[2001:db8::2]:3080`）。`127.0.0.1:3080`、`localhost:3080` 出现在 LAN socket 上一律 403（防 loopback/Host spoof）。主机名默认永不通过——不做 DNS 解析，不给攻击者可影响的解析链，请改用数字 IP 地址；例外是操作员按接口显式登记的主机名（如 `oneplus15`、`phone.tailnet.ts.net`）：登记后该接口接受 `名:3080`（大小写不敏感、可带一个结尾圆点），端口仍须等于监听端口，比较只是归一化字符串相等，从不做 DNS 查询，也不从请求中学习新名；未登记的保持 403，通配符、非 ASCII、下划线一律拒绝。Tailscale 本机名只作建议、永不自动生效（QA 结论：VPN+PTR 认证不了提供方身份）：打开主机名对话框时，用本机 VPN 自带 DNS 对本机 100.64/10（IPv4）做一次 PTR，再用 A 记录确认回同一地址，候选短名+FQDN 以只读按钮列出，点一下填入输入框、仍须按保存才生效（同样校验、同样撤销全部会话）；建议缓存 5 分钟，按当前 VPN 网络、接口和地址匹配；切换 VPN 或地址后不复用旧建议，点击建议时也会复查。同一 VPN 和地址下仅改名时，不会即时检测；缓存到期后重新打开对话框才会再查询。已经保存的名称属于手动配置，不随建议过期而删除；例外模式与撤销语义不变。无可用结果时仍可手动输入。DNS 查询绑定到该 VPN 网络的 socket 并直连其 DNS（未绑定的一律不可信），请求路径上永不做 DNS；不经过 Host 头、API key 或 root。发现的名对可一键批准填入输入框（仍须按保存才生效，沿用手动表的校验与撤销语义；批准本身不做新的 DNS 查询，不自动添加未知名称）。已配名称只显示真实状态（生效中无密码、已保存需密码、已保存未提供服务、等待服务启动），从不笼统称为已放行。其细节与真机核验清单见 DESIGN 对应 round。生产代理永不监听回环：`127.0.0.1:3080` 只属于本机后端。

F11将后端实际端口未知的0保留为未就绪，不能偷偷回退3080；同代次鉴权更新到新实际端口时替换对应代理目标。普通业务401/403透传该请求，不把任意业务拒绝提升成整轮BrowserAuth失效。读头空闲连接与短请求分别限额，慢头连接不占满业务派发池。

接口/地址集合变化约每秒检查一次：回收旧连接及对应companion，保留本轮监听与LAN token；出现的新地址按当前策略自动绑定（沿用全局策略，含已明确选择的免密码），消失的地址关闭并撤销其监听，保留的地址与会话不受影响；无一能绑则本轮退役，等待网络恢复后由保活重启。快速在相同接口、相同地址间替换网络不保证被观察到。候选地址由[LanAddressPolicy](../app/src/main/java/com/deepseekharness/app/util/LanAddressPolicy.java)选取up、非loopback的可用单播（IPv4 全系 + IPv6 GUA/ULA，不限 RFC1918/CGNAT，不看接口名，不做 DNS）；显示地址只是保守候选，不是网络可达证明。

## 失败时按这一顺序看

| 现象 | 含义与处理 |
|---|---|
| 没有可分享的LAN链接 | 先确认开关、系统本地网络权限、Web本轮是否真正就绪和已鉴权 |
| 401，`X-Dsha-Lan-Reason` | 缺失、旧或错误token；响应会清旧cookie，重新使用应用当前链接 |
| 503 | 后端尚未完成认证/就绪或目标不可用；不能靠重复输入旧token解决 |
| 浏览器停留在旧页面 | 旧cookie或旧服务链接不代表新一轮身份；重新打开当前链接 |
| 同网仍无法连接 | 核查手机IP、Wi-Fi隔离/VPN/防火墙和系统许可，不把网络故障当认证失败 |
| 本机Web可用、LAN不可用 | 两条入口独立，保留本机可用状态，再查代理与网络 |

LAN日志由服务脱敏后写入专用日志和logcat；不要将完整带token链接放进公开日志或缺陷截图。对外监听的关闭、连接停止和后端代次绑定应分别验证，不能仅凭UI开关变色声明撤销已生效。

## 源码与验证

配置入口：[ConfigFragment](../app/src/main/java/com/deepseekharness/app/ui/ConfigFragment.java)、[LocalNetworkAccess](../app/src/main/java/com/deepseekharness/app/bridge/LocalNetworkAccess.java)；认证状态：[LanAuthBridge](../app/src/main/java/com/deepseekharness/app/core/LanAuthBridge.java)、[LanTokenState](../app/src/main/java/com/deepseekharness/app/util/LanTokenState.java)；配对：[LanDevicePairing](../app/src/main/java/com/deepseekharness/app/util/LanDevicePairing.java)、[LanCookieHeader](../app/src/main/java/com/deepseekharness/app/util/LanCookieHeader.java)；失败响应：[LanFailureResponse](../app/src/main/java/com/deepseekharness/app/util/LanFailureResponse.java)。关联测试为 [LanAuthTest](../app/src/test/java/com/deepseekharness/app/LanAuthTest.java)、[LanAuthBridgeTest](../app/src/test/java/com/deepseekharness/app/core/LanAuthBridgeTest.java)、[LanTokenStateTest](../app/src/test/java/com/deepseekharness/app/util/LanTokenStateTest.java)、[LanDevicePairingTest](../app/src/test/java/com/deepseekharness/app/util/LanDevicePairingTest.java)、[LanCookieHeaderTest](../app/src/test/java/com/deepseekharness/app/util/LanCookieHeaderTest.java)。源码单测不能替代真实Wi-Fi、系统权限、网络隔离或长流设备验证。

固定 3080 修订的[test-lan-proxy.py](../tools/test-lan-proxy.py)在JDK17/21以实际生产代理加真实 LAN 地址 socket（测试 IP 由监听到的绑定地址经 DI 提供，可经 `dsha.test.lan.host` 覆盖；永不假定回环）执行全部回归：多地址同号监听、回环独占、第二同应用占位可见失败、配对跨重启与换密码撤销。Android Context/许可/日志为宿主stub，未操作设备、ADB、真实Wi-Fi切换或运行APK；未知OEM/热点/VPN兼容仍未验证。精确最终执行范围由本轮交付回执绑定，不能把本段当手机LAN验收。
