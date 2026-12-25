# 予定を共有するとき、どの情報を返すか

[概要に戻る](../README.md)

旅行の幹事は自分用のメモを残せます。同行者には集合時刻や場所、予算を共有します。
共有リンクを発行したあとでも、幹事はそのリンクを無効にできます。

以下はアプリ本体のコードの抜粋です。前後のクラス、依存関係、設定を省略しています。

## Spring Bootで共有リンクの状態を確認する

共有用の読み取り処理では、リンクの有効性を確認してから、リンクに紐づく予定を取得します。
非公開の情報がレスポンスに混ざらないよう、共有用に定義した型に変換します。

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

| ケース | 閲覧リクエストの結果 |
| --- | --- |
| 有効なリンク | 200。公開項目だけを返す |
| 形式が正しいが未登録のトークン | 404。対象が見つからない |
| 無効化・期限切れ・予定の削除 | 410。閲覧不可 |

ローカルのブラウザテストでは、発行したリンクを未ログインのブラウザで開き、作成者が無効化した後に再度アクセスして結果を確かめました。

### 公開項目を型で表現する

作成者の非公開メモを共有用の型に含めず、公開説明と集合・解散場所を明示します。予算計算には公開する予定項目から必要な金額だけを渡します。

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

## Reactで概算の範囲を知らせる

サーバー側で計算した金額と未定件数を受け取ります。未定の費用がある場合は、表示中の金額にその費用が含まれていないことを明示します。

```tsx
const summary = plan.budgetSummary
const budgetNote = summary.unknownCostItemCount > 0 ? '金額未定の項目を含まない概算です。'
  : [summary.estimatedTotalMin, summary.estimatedTotalMax, summary.estimatedPerPersonMin, summary.estimatedPerPersonMax].some(value => value === null)
    ? '一部の金額が未算出です。' : '登録された費用の概算です。'
```

金額が未算出の場合と無料の場合を区別する処理は [publicYen.ts](../samples/publicYen.ts) で確認できます。

## AWS CDKで通信の許可範囲を絞る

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
private allowConnection(id: string, source: ec2.CfnSecurityGroup, target: ec2.CfnSecurityGroup, port: number) {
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
