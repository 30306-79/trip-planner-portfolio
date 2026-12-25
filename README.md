# Trip Planner

**旅程と予算を、ひとつのリンクで同行者に共有するWebアプリです。**

集合時刻が変わるたびに、幹事が旅程を送り直す手間を減らしたいと考え、開発しました。同行者は会員登録なしで、同じリンクから最新の予定を確認できます。

[共有画面の全体を見る](docs/shared-plan.png) · [AWS構成図（PDF）](docs/aws-architecture.pdf) · [実装とテスト](docs/implementation.md)

![幹事のホーム画面と、同行者がスマートフォンで見る京都旅行のタイムライン](docs/preview.png)

ホームと共有画面の一部。Reactのフロントエンドをローカルで起動し、模擬APIからサンプルデータを読み込んで撮影しました。

**開発状況**　主要機能を実装し、AWS環境をCDKで定義しました。現在はデプロイ前です。公開後にデモURLを別途ご案内します。

| 領域 | 使用技術 |
| --- | --- |
| バックエンド | Java 21、Spring Boot、PostgreSQL、Flyway |
| フロントエンド | React、TypeScript、Vite |
| インフラ・CI | AWS CDK（TypeScript）、Docker、GitHub Actions |
| テスト | JUnit、Testcontainers、Playwright |

## AWS構成

![CloudFrontが画面のリクエストをS3へ、APIのリクエストを内部ALB経由でECSへ振り分け、アプリがCognitoとRDSに接続する構成](docs/aws-architecture.png)

画面は非公開のS3からCloudFront経由で配信します。APIと認証のリクエストはキャッシュせず、VPCオリジン経由で内部ALBに転送します。Cognitoの認証トークンはSpring Boot側で管理し、Reactには渡しません。

<details>
<summary>デモ環境での設計判断と、継続運用に向けた課題</summary>

**コストとアクセス制御**

NAT Gatewayの固定費を省くため、Fargateの外向き通信にはパブリックIPv4を使います。アプリの受信は内部ALBからの8080番、DBの受信はアプリからの5432番に絞りました。

**通信の暗号化**

ブラウザからCloudFrontまではHTTPS、アプリからRDSまではTLSです。CloudFrontから内部ALB、内部ALBからアプリの区間はHTTPで、通信内容は暗号化されません。継続運用に向けては、認証情報が通る内部区間のTLS化と証明書の更新方法を検討します。

**障害時の影響**

内部ALBは2つのAZに配置しますが、デモ時のECSは1タスク、RDSはSingle-AZです。タスクの入れ替え中は利用できない時間が生じ得ます。継続運用では、許容できる停止時間に応じて複数AZへのタスク分散、セッションの共有、RDSのMulti-AZ化を検討します。

[通信ルールとCDKのテスト例を見る](docs/implementation.md#aws-tests)

</details>

## 実装で工夫したこと

| 利用場面 | 設計上の判断 |
| --- | --- |
| [予定の並べ替え](docs/implementation.md#reorder) | 全件のバージョンを照合し、古い画面からの上書きを防ぎます。 |
| [同行者への共有](docs/implementation.md#share) | 共有APIの返却項目を絞り、幹事の非公開メモを除外します。 |
| [旅費の集計](docs/implementation.md#budget) | 判明分の小計と未定件数を分け、無料の予定と区別します。 |

<details>
<summary>サンプルを手元で試す（Java 21 / Node.js 24）</summary>

AWSアカウントやDBは不要です。リポジトリのルートで実行できます。

```shell
java samples/BudgetExample.java
node --test samples/publicYen.test.mjs
```

2人旅で昼食が1人1,500円、宿泊が1室18,000円、陶芸体験の費用が未定の場合、**小計21,000円、1人10,500円、費用未定1件**となります。[Javaの集計処理](samples/BudgetExample.java)で入力の境界値を、TypeScriptの[表示関数](samples/publicYen.ts)で無料と未算出の違いを確認できます。

</details>

## 開発体制

個人で要件と設計方針を決め、変更内容のレビューとマージ判断を担当しています。設計の検討にはChatGPTを、実装やテストの作成・実行にはCodexを活用しています。
