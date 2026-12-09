# 支援性分析

本報告評估 ECIF 所選用的社群元件在「能支援多久、由誰支援、出事時怎麼辦」三個面向的風險。

**查證基準**：所有事實皆於 **2026-12-08** 實際存取來源頁面查證，並於各項附上 URL。查不到或來源未明載者標示「未查證」，不以推測補足。版本與日期會隨時間變動，引用本報告時應重新確認。

---

## 1. PostgreSQL 版本與支援政策

### 1.1 支援年限

社群對每個大版本提供自首次發布起 **5 年**的支援（https://www.postgresql.org/support/versioning/ ，2026-12-08 查證）。支援期間只提供 minor 版本的修正，不提供功能增補；期滿後即不再發布任何修補，包含安全性修補。

授權條款明文排除維護義務：「...HAS NO OBLIGATIONS TO PROVIDE MAINTENANCE, SUPPORT, UPDATES, ENHANCEMENTS, OR MODIFICATIONS.」（https://www.postgresql.org/about/licence/ ，2026-12-08 查證）。這句話是整份報告的前提：社群版沒有任何形式的支援承諾，所有「支援」都是慣例與社群善意，不是合約。

### 1.2 本 POC 相關版本的生命週期

| 版本 | GA 日期 | EOL 日期 | 今日最新 minor |
|---|---|---|---|
| PostgreSQL 18 | 2025-09-25 | 2030-11-14 | 18.7 |
| PostgreSQL 19 | 2026-11-19 | 2031-11-19 | 19.0 |

來源：https://www.postgresql.org/support/versioning/ （2026-12-08 查證）。次要來源 https://endoflife.date/postgresql （2026-12-08 查證）與官方一致，惟該站將 19.0 的發布日列為 2026-11-16，與官方的 2026-11-19 不符，應以官方為準。

目前仍在支援的分支為 19、18、17、16、15；14 已於 2026-11-12 EOL（同上來源）。

對本 POC 的意義：主測採 18.x，可用支援期到 2030-11，距今約 3 年 11 個月，足以涵蓋一般的導入與穩定期。PG 19 剛 GA 不到一個月，支援期更長，但生態相容性尚未成熟（見第 2.2 節的 Patroni 相容宣告）。

### 1.3 Minor 發布節奏

官方排程為每季至少一次，即每年 4 次，目標日為 2、5、8、11 月的第二個星期四（https://www.postgresql.org/developer/roadmap/ 與 https://www.postgresql.org/support/versioning/ ，2026-12-08 查證）。已公告的 2027 年排程為 02-11、05-13、08-12、11-11。下一個大版本 PostgreSQL 20 預計 2027 年 9 月（同前）。

值得注意的是，PostgreSQL 18 在約 14 個月內已發布到 18.7，高於每年 4 次的基準，顯示存在非排程（out-of-cycle）的安全性發布。官方安全政策明文允許依嚴重度提前發布（https://www.postgresql.org/support/security/ ，2026-12-08 查證）。維運規劃上不能假設 minor 升級一年只需處理四次。

---

## 2. 各元件的維護狀態與風險

### 2.1 pgBackRest（備份／PITR）— 本堆疊中風險最高的單一元件

**授權**：MIT（LICENSE 檔原文 "The MIT License (MIT)"，版權人為 The PostgreSQL Global Development Group 與 David Steele；https://github.com/pgbackrest/pgbackrest/blob/main/LICENSE ，2026-12-08 查證）。

**目前版本**：2.60.1，發布於 2026-11-16（https://github.com/pgbackrest/pgbackrest/releases 與 https://pgbackrest.org/ ，2026-12-08 查證）。

#### 2.1.1 2026 年的維護中斷事件

| 日期 | 事件 |
|---|---|
| 2026-04-27 | 維護者 David Steele 公告「pgBackRest Is No Longer Being Maintained」，原因為贊助不足；文中預期未來可能出現由新維護者主導的 fork |
| 2026-05-04 | 公告「Maintenance Update」：重新評估後資金「all but certain」，專案將繼續，並呼籲使用者暫緩 fork |
| 2026-05-18 | 公告「pgBackRest Will Continue!」：確認已有贊助聯盟出資支持後續開發 |

來源：https://pgbackrest.org/news.html （2026-12-08 查證）。第三方獨立佐證：LWN.net「pgBackRest will continue」，2026-05-19（https://lwn.net/Articles/1073470/ ，2026-12-08 查證），其中記載 Steele 曾於 2026 年 4 月將專案 archive。

**兩點需要修正的常見理解**：

1. **不是「由聯盟接管」**。原維護者 David Steele 並未交棒，治理權未移轉。改變的是資金模式——從單一金主改為贊助聯盟。官方貼文用語為 "fund ongoing development"，而非移轉維護權。
2. **根因是單一金主結束支持**。原本的唯一金主 Crunchy Data 現已列為 "past sponsor"（https://pgbackrest.org/ ，2026-12-08 查證）。

#### 2.1.2 今日的客觀狀態

- GitHub repository 未被封存（API 回報 `archived: false`，https://api.github.com/repos/pgbackrest/pgbackrest ，2026-12-08 查證），即 4 月的 archive 已被還原。
- 最近提交為 2026-12-04、2026-12-01、2026-11-28，維護活躍（https://github.com/pgbackrest/pgbackrest/commits ，2026-12-08 查證）。
- 目前贊助者：AWS、Supabase、pgEdge、Tiger Data、Percona、Eon、Xata、Dalibo、Data Egret（https://pgbackrest.org/ ，2026-12-08 查證）。
- 可量化的中斷痕跡：2.58.0（2026-01-19）到 2.59.0（2026-07-20）之間有約 6 個月的發布空窗，對應 4 至 5 月的維護危機；恢復後發布節奏明顯加密。

#### 2.1.3 弱加密子金鑰問題

官方於 **2026-10-04** 公告「Weak Encryption Subkeys and Salts」，明載 **2.59.3 之前的版本**未檢查產生隨機加密資料時的錯誤（https://pgbackrest.org/news.html ，2026-12-08 查證）。修補版本為 **2.59.3**，發布於 2026-10-04（https://github.com/pgbackrest/pgbackrest/releases/tag/release/2.59.3 ，2026-12-08 查證）。

- **技術成因**：OpenSSL 無法自作業系統取得隨機資料時的失敗被忽略，子金鑰與 salt 改由記憶體殘留資料產生，且不回報錯誤（https://pgbackrest.org/release.html ，2026-12-08 查證）。
- **影響範圍**：僅影響已啟用加密的 repository；未加密者不受影響。另涵蓋以 OpenSSL 1.0 建置的版本。
- **衝擊**：`archive.info` 的弱子金鑰會暴露 repository 內所有 WAL；`backup.info` 的弱子金鑰會暴露所有備份，包含升級後新建的備份。
- **最關鍵的維運意涵**：**升級本身不足以修復**。子金鑰由 `stanza-create` 產生一次並沿用整個 stanza 的生命週期，升級不會替換既有的弱金鑰，必須在新的 repository 重建 stanza。
- **偵測方式**：解碼 `archive.info` 與 `backup.info` 的子金鑰並統計零位元組，≥6 個零位元組即視為弱（實測弱金鑰多為 ≥13 個）。此檢測無法偵測 OpenSSL 1.0 下產生的弱金鑰。
- **CVE 編號：未查證——查無任何 CVE 指派給此議題**。官方公告與 release notes 皆未給 CVE；GitHub Security Advisories 顯示「There aren't any published security advisories」（https://github.com/pgbackrest/pgbackrest/security/advisories ）；NVD 以關鍵字 `pgbackrest` 查詢回傳 0 筆（https://services.nvd.nist.gov/rest/json/cves/2.0?keywordSearch=pgbackrest ）。以上皆 2026-12-08 查證。

這是具體的維運風險：此議題屬廠商自行揭露的安全公告，無 CVE 追蹤，**仰賴 CVE 掃描器的流程不會掃出它**。

#### 2.1.4 風險結論

- 結構風險未解除：專案仍由單一維護者主導，資金來自贊助聯盟而非制度性支持。2026 年已實際發生過一次停止維護的宣告，不能視為不會再發生。
- 本 POC 的對應作法：採用 ≥2.60.1；以 ENC-01 執行弱金鑰的零位元組檢測；以 BKP-01 演練內建的 `pg_basebackup --incremental` 加 `pg_combinebackup` 作為替代路徑，確認在最壞情況下仍有可行退路（該路徑的能力限制詳見 Oracle 缺口報告第 4 項）。

### 2.2 Patroni（HA 管理）

- **授權**：MIT（https://github.com/patroni/patroni/blob/master/LICENSE ，2026-12-08 查證）。
- **目前版本**：4.1.5，發布於 2026-08-12（https://github.com/patroni/patroni/releases ，2026-12-08 查證）。
- **分支維護**：同時維護 4.1、4.0、3.3 三條線。2026-08-12 同日亦發 4.0.11；2026-07-07 同時發 4.1.4、4.0.10、3.3.11。
- **發布節奏**：2026 年為 04-08、04-21、05-05、07-07、08-12，約每 1 至 2 個月一批，常跨分支同時出版。
- **維護活躍度**：最近提交為 2026-12-08（查證當日）、12-04、12-03，高度活躍。
- **企業背書：部分未查證**。README 僅稱專案「formerly known as Zalando's Patroni」，未宣稱任何公司為現任贊助者（https://github.com/patroni/patroni/blob/master/README.rst ，2026-12-08 查證）；LICENSE 版權行為 "Copyright (c) 2025 Compose, Zalando SE, Patroni Contributors"。實際維護者由 release 簽署可見，但無官方治理文件可佐證支持結構。
- **對本 POC 的風險**：相容宣告止於 PostgreSQL 18.6，PG 19 屬未宣告支援組合。PG 19 預設 `max_locks_per_transaction=64` 會使鎖表容量減半，PG 19 軌必須顯式設為 128。此風險由 VER-08 的相容性 Gate 量化。

### 2.3 etcd（分散式設定儲存）

- **授權**：Apache-2.0（GitHub API licence 欄位，2026-12-08 查證）。
- **目前版本**：3.7.4，發布於 2026-11-19；同期各線最新為 3.6.17（2026-11-18）與 3.5.36（2026-11-18）（https://github.com/etcd-io/etcd/releases ，2026-12-08 查證）。
- **CNCF 狀態**：已畢業（Graduated）。2018-12-11 以 Incubating 加入，2020-11-24 升級為 Graduated（https://www.cncf.io/projects/etcd/ ，2026-12-08 查證）。這是本堆疊中治理結構最健全的元件。
- **支援版本政策**：維護當前版本加前兩個版本，共 3 條 minor 線。原文為「The etcd project maintains release branches for the current version and two previous releases」，並明示「When v3.8 is released, v3.5 goes out of support」（https://etcd.io/docs/v3.6/op-guide/versioning/ ，2026-12-08 查證）。
- **維運意涵**：etcd 的支援窗口是**相對式而非日期式**，無法事先排定 EOL 日期。規劃時的準則應是「落後不超過 2 個 minor」，而非「到某年某月前都安全」。這與 PostgreSQL 的固定 5 年制不同，兩者的升級節奏需要分開管理。
- **維護活躍度**：最近提交 2026-12-07，高度活躍。

### 2.4 PgBouncer（連線池）

- **授權**：ISC（COPYRIGHT 檔原文 "ISC License"，Copyright (c) 2007-2009 Marko Kreen, Skype Technologies OÜ；https://github.com/pgbouncer/pgbouncer/blob/master/COPYRIGHT ，2026-12-08 查證）。註：GitHub API 將其標為 `NOASSERTION`，但檔案本身明載 ISC。
- **目前版本**：1.26.1，發布於 2026-10-14（https://www.pgbouncer.org/ ，2026-12-08 查證）。
- **發布節奏**：約每年 2 至 4 次，為本堆疊中最慢者。近期為 1.26.0（2026-09-23）、1.25.2（2026-05-08）、1.25.1（2025-12-03）、1.25.0（2025-11-09）、1.24.1（2025-04-16）、1.24.0（2025-01-10）。
- **維護活躍度**：最近提交 2026-12-04、2026-11-25，活躍；CI 已在測試 PostgreSQL 19。
- **維護者與企業背書：未查證**。官網僅標示「Website © 2026 PgBouncer Authors」，未具名任何維護者或贊助公司（https://www.pgbouncer.org/ ，2026-12-08 查證）。
- **安全性紀錄**：1.26.1 修補 3 個 CVE，全部於 2026-10-14 公告（https://www.pgbouncer.org/2026/10/pgbouncer-1-26-1 ，2026-12-08 查證；NVD 交叉確認三者皆 published 2026-10-14，https://services.nvd.nist.gov/rest/json/cves/2.0?keywordSearch=pgbouncer ）：
  - **CVE-2026-107350**：驗證繞過。知道任一 SCRAM 使用者密碼的用戶端可登入為任何其他 SCRAM 使用者，含 admin 與後端 superuser。成因為連線至不存在的資料庫時，SCRAM 驗證過程中處理了第二個 StartupMessage。**屬高嚴重度權限提升。**
  - **CVE-2026-107349**：未經驗證即可觸發的無窮迴圈 DoS（startup `options` 參數中出現空的 option 名稱，且 `ignore_startup_parameters` 非空時）。
  - **CVE-2026-107348**：未經驗證即可觸發的無窮迴圈 DoS（封包緩衝區成長邏輯整數溢位，僅在 `max_packet_size` 設高於預設值時）。
  - 官方公告未載明受影響的版本範圍，此點未查證。
- **風險結論**：發布節奏最慢、無具名維護者或企業背書，且 2026 年才修補過一個驗證繞過等級的漏洞。本 POC 必須使用 ≥1.26.1，並將 PgBouncer 列為升級優先序最高的元件。另需注意 PgBouncer 位於認證路徑上，其漏洞的影響面比一般元件大。

---

## 3. 社群支援管道與商業支援選項

本節只陳述事實，不推薦任何特定廠商或方案。

### 3.1 社群管道

**郵件列表**（https://www.postgresql.org/list/ ，2026-12-08 查證，共列 98 個列表）

- `pgsql-general`：一般使用者討論，涵蓋非 bug 的 SQL 與安裝問題。
- `pgsql-bugs`：官方導引為使用 bug 回報表單提交，而非直接寄信。
- 其他主要列表：`pgsql-hackers`（開發）、`pgsql-announce`（公告）、`pgsql-admin`、`pgsql-performance`、`pgsql-novice`、`pgsql-sql`。
- 分類統計：User lists 10、Developer lists 9、Regional 12（含中文的 `pgsql-zh-general`）、Associations 2、User groups 7、Project lists 15、Inactive 43。

**即時通訊**

- IRC 為官網唯一列出的即時管道：Libera Chat（irc.libera.chat），頻道 `#postgresql`、`#postgresql-lounge`、`#postgresql-eu`，另有數個語言別頻道（https://www.postgresql.org/community/irc/ ，2026-12-08 查證）。
- **Slack 與 Discord 的官方地位：未查證**。postgresql.org 的 community 與 IRC 頁面均未列出 Slack 或 Discord（https://www.postgresql.org/community/ ，2026-12-08 查證）。確實存在名為 PostgreSQL Slack 的工作區（Patroni README 指向其 `#patroni` 頻道），但其官方地位未經 postgresql.org 確認。
- 官網明確標註 Stack Overflow 與 Facebook 社團「are not run by the PostgreSQL Project, and the PostgreSQL Code of Conduct may not apply」（https://www.postgresql.org/support/ ，2026-12-08 查證）。

**Bug 回報流程**：須先閱讀 bug reporting guidelines，再使用回報表單提交；回報內容會進入 `pgsql-bugs` 列表追蹤（https://www.postgresql.org/support/ ，2026-12-08 查證）。

### 3.2 安全性議題的處理

來源：https://www.postgresql.org/support/security/ （2026-12-08 查證）。

- **回報信箱**：`security@postgresql.org`（PostgreSQL 本體與安裝程式）。相關專案分流：pgJDBC 為 `pgsql-jdbc-security@lists.postgresql.org`，pgAdmin 為 `security@pgadmin.org`。官方指引為不確定時逕寄 `security@postgresql.org`。
- **漏洞定義（原文）**：「an issue that allows a user to gain access to privileges or data that they do not have permission to use, or allows a user to execute arbitrary code through a PostgreSQL process.」
- **不構成漏洞**：superuser 自身的操作；由已驗證且合法 SQL 造成的 DoS 通常不視為安全性問題。
- **處理流程**：驗證後由 Security Team 修復，目標納入下一次排程的 minor 更新；視回報時機、嚴重度與修復複雜度，可能延後或發布 out-of-cycle 版本。
- **專案不提供 bug bounty。**
- **通知訂閱**：`pgsql-announce` 列表，可設定 Security 標籤。

**CVE 發布**：PostgreSQL 專案本身是 CVE Numbering Authority（CNA），Root 為 Red Hat。涵蓋範圍包含 PostgreSQL、其各平台封裝、pgJDBC、psqlODBC、pgAdmin、**PgBouncer**、PostgreSQL Anonymizer 與 pgvector（同前來源）。

**對本堆疊的重要意涵**：PgBouncer 在 CNA 涵蓋範圍內，故有正式 CVE 編號；**pgBackRest、Patroni、etcd 均不在**此 CNA 範圍內。這與第 2.1.3 節「pgBackRest 弱金鑰議題無 CVE」的發現一致，也代表既有的 CVE 掃描流程對這三個元件存在系統性盲區。

### 3.3 SLA 的實際狀況

**社群從未給出任何 SLA 或回應時間承諾。** postgresql.org 的 support 與 community 頁面均無 SLA 字樣（2026-12-08 查證）。最接近正式聲明者為授權條款的免責段落（見第 1.1 節）。唯一的時間性陳述是安全修補「目標納入下一次排程 minor 更新」，且官方明文保留延後的權利。

### 3.4 商業支援選項

官方維護專業支援廠商目錄（https://www.postgresql.org/support/professional_support/ ，2026-12-08 查證），按地區分為 6 個子頁。今日實際清點各區條目數（以頁面條目標題計數並與 Website 欄位交叉比對，誤差 ±1）：

| 地區 | 條目數 |
|---|---|
| Europe | 159 |
| Asia | 98 |
| North America | 92 |
| South America | 52 |
| Oceania | 26 |
| Africa | 24 |
| **合計** | **約 451** |

每筆條目的欄位結構（視廠商填寫而定，非全部必填）：Website、Description、Provides、Employees、Office locations、Hours、Languages、Customer example、Experience、Contact information。列名方式為廠商自行透過表單申請登錄。

該頁**未載明** PostgreSQL 專案對所列廠商有任何驗證、審核或背書——這是「頁面未陳述」，而非「已確認無審核」。另有獨立的 PostgreSQL 專屬託管商清單（https://www.postgresql.org/support/professional_hosting/ ）。

**本報告不對任何廠商作推薦或排名。** 評估商業支援時需自行確認的事項至少包括：是否涵蓋本堆疊的全部元件（多數廠商的支援範圍是 PostgreSQL 本體，Patroni、pgBackRest、etcd、PgBouncer 未必在內）、回應時間承諾、是否提供修補回移、以及所在時區的覆蓋。

---

## 4. 建議的版本升級與風險監測做法

### 4.1 版本策略

- **PostgreSQL**：主線跟隨 18.x 的最新 minor。每年四次的排程 minor 納入固定維護視窗，另保留處理 out-of-cycle 安全發布的機制（18 系列的實際發布頻率高於排程基準）。18 的 EOL 為 2030-11-14，距今約 3 年 11 個月，大版本升級的評估應在 2029 年啟動，不要等到支援期末。
- **PG 19 的時機**：19 已 GA，但 Patroni 的相容宣告止於 18.6，屬未宣告支援組合。建議以獨立軌持續驗證（本 POC 的 VER-08），待 Patroni 正式宣告支援後再評估主線遷移。
- **etcd**：以「落後不超過 2 個 minor」為準則，而非以日期規劃。這是由其相對式支援政策決定的，無法事先排定 EOL。
- **PgBouncer**：列為升級優先序最高的元件。它位於認證路徑上，發布節奏最慢，且 2026 年修補過驗證繞過等級的漏洞；版本必須 ≥1.26.1。
- **pgBackRest**：版本必須 ≥2.60.1。若現行環境使用加密 repository 且曾以 <2.59.3 的版本執行過 `stanza-create`，必須執行零位元組檢測，必要時在新 repository 重建 stanza——升級本身不修復既有的弱金鑰。

### 4.2 風險監測

- **CVE 掃描涵蓋不到的部分要人工補**。pgBackRest、Patroni、etcd 不在 PostgreSQL CNA 範圍內，其安全問題可能完全沒有 CVE 編號（pgBackRest 的弱金鑰議題即是實例）。因此除了自動掃描之外，必須定期人工檢視這三個專案的 release notes 與 news 頁面。建議頻率為每月一次，並在每次 minor 升級前再檢視一次。
- **訂閱公告來源**：`pgsql-announce`（可設 Security 標籤）、各專案的 GitHub releases。
- **維護狀態的定期複查**：pgBackRest 的 2026 年事件說明「維護狀態」本身是會變的風險項，不是一次確認就可以放著的屬性。建議每季複查一次本報告第 2 節的四個元件：最近提交日期、最近發布日期、贊助結構是否變動。發布空窗超過 6 個月（pgBackRest 在危機期間的實際表現）應視為預警訊號。
- **替代路徑要維持可執行**。對維護風險最高的 pgBackRest，替代備份路徑不能只停留在文件上；本 POC 以 BKP-01 實際演練內建的增量備份與合併還原，建議上線後也納入定期演練，否則替代方案在真正需要時未必可用。

### 4.3 升級前的固定檢查項

- 相容性矩陣：PostgreSQL 與 Patroni、pgBackRest、exporter 群的版本組合是否在各自宣告的支援範圍內。
- collation 版本：作業系統或 ICU 升級會使既有索引的排序假設失效，升級後必須檢查 `pg_collation` 的版本欄位並在必要時重建索引。
- 計畫劣化：社群版沒有 SQL Plan Management，無法凍結執行計畫。大版本升級後必須重建統計並執行功能性驗證，讓計畫變動在維護視窗內暴露，而非在上線後。
- 回退路徑：`pg_upgrade --link` 模式失敗無法回退，升級前必須有已驗證可還原的備份，且該備份的還原演練要在升級當次之前完成而非當下。

---

## 5. 本報告的限制

- 所有版本號與日期為 2026-12-08 的狀態，會隨時間失效。
- 標示「未查證」者共五項：pgBackRest 弱加密子金鑰議題的 CVE 編號（經四個來源確認不存在，非查不到）、Patroni 的現任企業贊助者、PgBouncer 的具名維護者與企業背書、PgBouncer 三個 CVE 的受影響版本範圍、PostgreSQL Slack 與 Discord 的官方地位。
- 商業支援廠商的實際服務品質、價格與支援範圍未經查證，本報告僅確認該目錄存在及其結構。
