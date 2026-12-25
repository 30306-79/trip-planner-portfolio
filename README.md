# Trip Planner

**旅行の日程と予算を、ひとつのリンクで同行者に共有するWebアプリです。**

集合時刻が変わるたびに旅程を送り直す手間を減らすため、幹事が予定を更新すると、同行者が同じリンクから最新の内容を確認できるようにしました。閲覧に会員登録は不要です。

主要機能を実装し、AWS環境をCDKで定義しました。現在はデプロイ前です。このリポジトリには、設計資料とアプリ本体から抜粋した実装例を収録しています。

[バックエンドの実装とテスト](docs/implementation.md) · [予算集計のJavaコード](samples/BudgetExample.java) · [AWS構成図（PDF）](docs/aws-architecture.pdf)

| 領域 | 使用技術 |
| --- | --- |
| バックエンド | Java 21、Spring Boot、PostgreSQL、Flyway |
| フロントエンド | React、TypeScript、Vite |
| インフラ・CI | AWS CDK、Docker、GitHub Actions |
| テスト | JUnit、Testcontainers、Playwright |

## AWS構成

![CloudFrontが画面のリクエストをS3へ、APIのリクエストを内部ALB経由でECSへ振り分け、アプリがCognitoとRDSに接続する構成](docs/aws-architecture.png)

- **認証**　Spring BootがCognitoと連携し、認証トークンをサーバー側で管理します。
- **通信と費用**　デモ環境ではNAT Gatewayの固定費を抑えるため、Fargateの外向き通信にパブリックIPv4を使います。アプリへの受信は内部ALBからに限定します。

## 実装で工夫したこと

| 利用場面 | 設計上の判断 |
| --- | --- |
| 予定を並べ替える | 別の画面で保存した変更を上書きしないように、更新前に対象全件のバージョンを照合します。 |
| 同行者に予定を見せる | 共有用APIの返却項目を絞り、幹事の非公開メモを除外します。 |
| 旅費の一部が未定 | 判明分の小計と未定件数を分けて表示し、無料の予定と区別します。 |

<details>
<summary>サンプルを手元で試す（Java 21 / Node.js 24）</summary>

AWSアカウントやDBは不要です。リポジトリのルートで実行できます。

```shell
java samples/BudgetExample.java
node --test samples/publicYen.test.mjs
```

2人旅で昼食が1人1,500円、宿泊が1室18,000円、観光費が未定の場合、**小計21,000円、1人10,500円、費用未定1件**となります。Javaで集計と入力の境界値を、TypeScriptの[表示関数](samples/publicYen.ts)で無料と未算出の違いを確認できます。

</details>

## 開発体制

個人開発として要件と設計方針を決め、変更内容のレビューとマージ判断を担当しています。設計の検討にはChatGPTを、実装やテストの作成・実行にはCodexを活用しています。
