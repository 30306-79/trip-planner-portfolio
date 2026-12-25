# Trip Planner の実装とテスト

[Trip Planner に戻る](../README.md) · [AWS構成図を開く](aws-architecture.pdf)

[並べ替え](#reorder) · [共有リンク](#share) · [予算集計](#budget) · [認証とAWS](#aws-tests)

アプリ本体から、設計上の判断と、それを確かめるテストを抜粋しました。各項目を開くとコードを読めます。

<a name="reorder"></a>

## 予定を並べ替えるときの競合を防ぐ

同じ旅行の予定を2つのタブで開き、先に片方のタブで行き先を変更したとします。もう片方で古い予定を並べ替えた場合、順番が変わらない項目も含めて更新の有無を調べます。1件でもバージョンが古ければ **409 Conflict** を返し、一部だけが並べ替わるのを防ぎます。

| 処理 | 役割 |
| --- | --- |
| Controller | 日時未定の項目の並び順を受け取り、入力を検証してServiceに渡す |
| Repository | 所有者と削除状態を条件に、更新対象の親プランをロックして取得する |
| Service | 項目の過不足と全件のバージョンを確認し、1つのトランザクションで順序を更新する |

親プランのロックは同時に進む更新を順番に処理するために使います。すでに保存された変更を古い画面から上書きするケースは、項目のバージョン照合で検出します。

<details>
<summary>Java｜並べ替えAPIと更新前のチェック</summary>

**PlanController**

`PUT /api/v1/plans/{planId}/items/undated-order` で、日時未定の項目を新しい順序でまとめて受け取ります。

```java
@PutMapping(PLANS_PATH + "/{planId}/items/undated-order")
public List<PlanItemResponse> reorderUndatedPlanItems(
        @PathVariable UUID planId, @Valid @RequestBody ReorderUndatedItemsRequest request) {
    return reorderUndatedPlanItemsService.reorder(planId, request.toCommand())
            .stream().map(PlanItemResponse::from).toList();
}
```

**PlanRepository**

```java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("""
        select p from Plan p
        where p.id = :planId and p.ownerUserId = :ownerUserId and p.deletedAt is null
        """)
Optional<Plan> findOwnedNonDeletedForItemMutation(
        @Param("planId") UUID planId, @Param("ownerUserId") UUID ownerUserId);
```

**ReorderUndatedPlanItemsService**

重複IDや対象外の項目を含むリクエストは拒否します。次に、書き換えに入る前に全件を照合します。

```java
if (!requestedIds.equals(undated.keySet())) {
    throw new PlanItemOrderConflictException();
}
for (var requested : command.items()) {
    if (requested.version() != undated.get(requested.id()).getVersion()) {
        throw new PlanItemVersionConflictException();
    }
}
Instant now = clock.instant();
for (int index = 0; index < command.items().size(); index++) {
    undated.get(command.items().get(index).id()).reorderUndated(index, now);
}
```

書き込み時にJPAが検出する楽観ロックの競合も、バージョン不一致として扱います。

</details>

<details>
<summary>JUnit・Testcontainers｜古い画面からの保存でデータが変わらないことを検証</summary>

PostgreSQLを使った結合テストの一例です。同じ順序での再送信では行が変わらず、末尾の項目だけが古い場合にも全件が元の状態を保つことを確かめます。

```java
@Test
void noOpPreservesAllRowsButStillRejectsStaleVersionOfUnchangedItem() throws Exception {
    reorder(body(a, b, c)).andExpect(status().isOk());
    assertUnchanged();
    expectProblem(reorder(body(a, b, c).replace(entry(c), entry(c.getId(), 1))),
            409, "PLAN_ITEM_VERSION_CONFLICT");
    assertUnchanged();
}
```

</details>

<a name="share"></a>

## 閲覧専用リンクで非公開メモを守る

作成者用のレスポンスと共有用のレスポンスを分けました。同行者のブラウザに送るデータには、幹事の非公開メモを含めません。

| リンクの状態 | 共有用APIの応答 |
| --- | --- |
| 有効 | 200。予定の公開項目を返す |
| 正しい形式だが未登録 | 404。該当する予定を表示しない |
| 無効化済み・期限切れ・予定を削除済み | 410。予定を表示しない |

<details>
<summary>画面で見る｜幹事と同行者で何が変わるか</summary>

**幹事**は予定の詳細画面から、閲覧専用リンクを発行します。

![リンク発行前の幹事の管理画面](owner-share.png)

**同行者**は[共有画面](shared-plan.png)で集合場所、予算、日別の予定を確認できます。編集やリンク発行の操作は表示しません。

アプリ本体のReact画面に模擬APIを接続し、サンプルの京都旅行を表示しました。画面幅390pxと900pxで旅程と予算の表示を確認しました。次の2ケースもブラウザで検証しました。

| 模擬APIの応答 | 画面で確認した結果 |
| --- | --- |
| 無効化を想定した410 | リンクが利用できない旨を表示し、旅程を表示しない |
| 200だが非公開メモを含む | 応答形式の不一致として扱い、メモも旅程も表示しない |

ここで確認したのはフロントエンドの挙動です。サーバー側のリンク無効化は下のE2Eテストで扱います。

</details>

<details>
<summary>Spring Boot｜リンクの有効性を確認し、共有専用の型に変換する</summary>

```java
@Transactional(readOnly = true)
public PublicPlanDetailResult resolve(String token) {
    if (!codec.isCanonical(token)) {
        throw new PublicShareNotFoundException();
    }
    var link = links.findByTokenHash(codec.hash(token)).orElseThrow(PublicShareNotFoundException::new);
    var now = clock.instant();
    if (link.getRevokedAt() != null || link.isExpired(now)) {
        throw new PublicShareUnavailableException();
    }
    // The capability authorizes this lookup; owner-private lookup rules remain unchanged.
    var plan = plans.findById(link.getPlanId())
            .orElseThrow(() -> new IllegalStateException("Shared plan integrity failure."));
    if (plan.getDeletedAt() != null) {
        throw new PublicShareUnavailableException();
    }
    var publicItems = items.findForPublicDetailByPlanId(plan.getId()).stream()
            .map(PublicPlanItemResult::from).toList();
    var summary = BudgetSummaryCalculator.calculate(plan.getExpectedParticipantCount(), publicItems.stream()
            .map(item -> new BudgetCost(item.costMode(), item.costMin(), item.costMax())).toList());
    return PublicPlanDetailResult.from(plan, publicItems, summary);
}
```

共有用の型には集合場所、解散場所、公開説明を明示しています。

```java
public record PublicPlanDetailResult(
        UUID id, String title, PlanCategory category, PlanStatus status, Instant startAt, Instant endAt,
        int expectedParticipantCount, String meetingPoint, String dismissalPoint, String publicDescription,
        BudgetSummary budgetSummary, List<PublicPlanItemResult> items) {

    public PublicPlanDetailResult {
        items = List.copyOf(items);
    }

    static PublicPlanDetailResult from(Plan plan, List<PublicPlanItemResult> items, BudgetSummary summary) {
        return new PublicPlanDetailResult(plan.getId(), plan.getTitle(), plan.getCategory(), plan.getStatus(),
                plan.getStartAt(), plan.getEndAt(), plan.getExpectedParticipantCount(), plan.getMeetingPoint(),
                plan.getDismissalPoint(), plan.getPublicDescription(), summary, items);
    }
}
```

</details>

<details>
<summary>Playwright｜リンクを無効化した後の再アクセスを検証</summary>

ローカルのE2Eテストで、リンク発行後に未ログインのブラウザで予定を表示できることを確認します。以下は作成者が無効化した後、同じリンクを開き直したときの検証です。

```typescript
const viewer = await openPublic(410)
await expect(viewer.getByRole('alert')).toContainText('この共有リンクは利用できません')
await expect(viewer.getByRole('heading', { name: plan.title, exact: true })).toHaveCount(0)
```

</details>

<a name="budget"></a>

## 未定の旅費と無料の予定を区別する

2人で昼食が1人1,500円、宿泊が1室18,000円なら、小計は21,000円です。陶芸体験の費用が未定なら「未定1件」として別に数えます。無料なら0円の確定額として集計します。

作成者向けの一覧・詳細と共有画面で同じ集計処理を使い、画面側は表示に専念します。

<details>
<summary>Java・React｜金額の範囲と表示の扱い</summary>

[予算集計の実行例](../samples/BudgetExample.java) では部屋単位と人数単位を分け、1人分の端数を円単位で切り上げます。下限・上限の片方しか登録されていない場合、値が不足する側の合計は未算出とします。

```tsx
const summary = plan.budgetSummary
const budgetNote = summary.unknownCostItemCount > 0 ? '金額未定の項目を含まない概算です。'
  : [
      summary.estimatedTotalMin, summary.estimatedTotalMax,
      summary.estimatedPerPersonMin, summary.estimatedPerPersonMax,
    ].some(value => value === null)
    ? '一部の金額が未算出です。' : '登録された費用の概算です。'
```

[表示関数](../samples/publicYen.ts) と [テスト](../samples/publicYen.test.mjs) で、未算出と0円の違いを確認できます。

</details>

<a name="aws-tests"></a>

## 認証とAWSの設計

作成者のログインにはAmazon CognitoとOIDCの認可コードフローを使い、PKCEを有効にしています。認証トークンはSpring Boot側に保持し、Reactには渡しません。AWS実環境での疎通確認はこれからです。

<details>
<summary>Spring Security｜認証情報をサーバー側に保持する</summary>

ローカル開発環境とCognitoを使う環境を分け、認証済みのクライアント情報をHTTPセッションに保存します。

```java
@Bean
@Profile("!local")
OAuth2AuthorizedClientRepository oauth2AuthorizedClientRepository() {
    return new HttpSessionOAuth2AuthorizedClientRepository();
}
```

認可リクエストの結合テストでは、PKCEのチャレンジ方式がS256であることと、`state`・`nonce` が送信されることを検証します。

</details>

<details>
<summary>AWS CDK｜アプリとDBの通信経路を制限する</summary>

[構成図](aws-architecture.pdf) の内部ALBからアプリ、アプリからDBの通信に対応する抜粋です。送信元と宛先のセキュリティグループを指定し、必要なポートだけを許可します。

```typescript
const appPort = 8080
const databasePort = 5432

// スタック内でルールを作成する箇所
const backendRules = [
  ...this.allowConnection('AlbToEcs', albGroup, ecsGroup, appPort),
  ...this.allowConnection('EcsToRds', ecsGroup, rdsGroup, databasePort),
]

// 送信側・受信側に対応するルールを作成するメソッド
private allowConnection(
    id: string, source: ec2.CfnSecurityGroup,
    target: ec2.CfnSecurityGroup, port: number,
) {
    const egress = new ec2.CfnSecurityGroupEgress(this, `${id}Egress`, {
      groupId: source.attrGroupId, destinationSecurityGroupId: target.attrGroupId,
      ipProtocol: 'tcp', fromPort: port, toPort: port,
    })
    const ingress = new ec2.CfnSecurityGroupIngress(this, `${id}Ingress`, {
      groupId: target.attrGroupId, sourceSecurityGroupId: source.attrGroupId,
      ipProtocol: 'tcp', fromPort: port, toPort: port,
    })
    return [ingress, egress]
}
```

デモ環境ではFargateの外向き通信にパブリックIPv4を使い、NAT Gatewayの固定費を省きます。アプリへの受信元は内部ALBに限定します。
DBは外部に公開せず、アプリ側で接続先のホスト名と証明書を検証します。

ブラウザとCloudFrontの間はHTTPS、内部ALBを通るVPC内の区間はHTTP、DB接続はTLSです。長期運用に移る場合は、内部区間の暗号化、タスクの複数配置、DBの冗長化を再検討します。

</details>

<details>
<summary>AWS CDK Assertions｜DBの非公開設定とタスク起動条件を検証する</summary>

CDKが生成したCloudFormationテンプレートを、AWSに接続せずに検査します。構成図では見落としやすい設定変更を検出するため、次の条件をテストに含めています。

- RDSは隔離サブネットに配置し、外部公開を無効にする。保存時の暗号化を有効にし、接続にはTLSを要求する。
- 初期構築時はECSのタスク数を0にする。接続情報を準備した後、稼働用の設定で1に切り替える。

以下は本体のテストから、該当するプロパティに絞った例です。

```typescript
const stopped = templateFor('bootstrap')
const running = templateFor('bootstrap', 'running')

stopped.hasResourceProperties('AWS::RDS::DBSubnetGroup', {
  SubnetIds: [ref('IsolatedSubnet1'), ref('IsolatedSubnet2')],
})
stopped.hasResourceProperties('AWS::RDS::DBInstance', {
  PubliclyAccessible: false,
  StorageEncrypted: true,
})
stopped.hasResourceProperties('AWS::RDS::DBParameterGroup', {
  Parameters: { 'rds.force_ssl': '1' },
})
stopped.hasResourceProperties('AWS::ECS::Service', { DesiredCount: 0 })
running.hasResourceProperties('AWS::ECS::Service', { DesiredCount: 1 })
```

実際の通信と認証はデプロイ後の確認項目です。CloudFront経由でのログイン、DB接続、共有リンクの発行から無効化までをAWS上で確認する予定です。

</details>
