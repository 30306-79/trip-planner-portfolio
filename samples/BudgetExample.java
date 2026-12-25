import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Trip Planner の予算集計を JDK 21 のみで試すための抜粋。
 * 本体では別ファイルの型をここではネストし、実行例と回帰テストを追加。
 */
public final class BudgetExample {
    public static void main(String[] args) {
        var stay = new BudgetCost(BudgetMode.TOTAL, 18000, 18000);
        var lunch = new BudgetCost(BudgetMode.PER_PERSON, 1500, 1500);
        var unknown = new BudgetCost(null, null, null);
        var result = calculate(2, List.of(stay, lunch, unknown));
        System.out.printf("小計 %d円 / 1人あたり %d円 / 費用未定 %d件%n",
                result.estimatedTotalMin(), result.estimatedPerPersonMin(), result.unknownCostItemCount());
        check("宿泊・食事・観光", result, new BudgetSummary(21000L, 21000L, 10500L, 10500L, 1));
        testBoundaries(unknown);
        System.out.println("All checks passed.");
    }

    public static BudgetSummary calculate(int participants, List<BudgetCost> costs) {
        if (participants < 1 || participants > 20) {
            throw new IllegalArgumentException("Participant count must be between 1 and 20");
        }
        Objects.requireNonNull(costs, "Costs are required");
        if (costs.size() > 100) {
            throw new IllegalArgumentException("At most 100 item costs are allowed");
        }
        long minimum = 0;
        long maximum = 0;
        boolean hasMinimum = false;
        boolean hasMaximum = false;
        boolean missingMinimum = false;
        boolean missingMaximum = false;
        int unknownCount = 0;
        for (BudgetCost cost : costs) {
            Objects.requireNonNull(cost, "Item cost is required");
            if (cost.minimum() == null && cost.maximum() == null) {
                // Fully unknown items are excluded from numeric subtotals, never priced at zero.
                unknownCount++;
                continue;
            }
            long multiplier = cost.mode() == BudgetMode.PER_PERSON ? participants : 1L;
            if (cost.minimum() == null) {
                missingMinimum = true;
            } else {
                hasMinimum = true;
                minimum = Math.addExact(minimum, Math.multiplyExact(cost.minimum().longValue(), multiplier));
            }
            if (cost.maximum() == null) {
                missingMaximum = true;
            } else {
                hasMaximum = true;
                maximum = Math.addExact(maximum, Math.multiplyExact(cost.maximum().longValue(), multiplier));
            }
        }
        Long totalMinimum = hasMinimum && !missingMinimum ? minimum : null;
        Long totalMaximum = hasMaximum && !missingMaximum ? maximum : null;
        return new BudgetSummary(totalMinimum, totalMaximum,
                perPerson(totalMinimum, participants), perPerson(totalMaximum, participants), unknownCount);
    }

    private static Long perPerson(Long total, int participants) {
        if (total == null) {
            return null;
        }
        // Avoid floating-point rounding and the potentially overflowing (total + divisor - 1).
        return total / participants + (total % participants == 0 ? 0 : 1);
    }

    public enum BudgetMode {
        TOTAL,
        PER_PERSON
    }

    public record BudgetCost(BudgetMode mode, Integer minimum, Integer maximum) {

        public BudgetCost {
            if ((minimum != null && minimum < 0) || (maximum != null && maximum < 0)) {
                throw new IllegalArgumentException("Cost must not be negative");
            }
            if (minimum != null && maximum != null && minimum > maximum) {
                throw new IllegalArgumentException("Cost minimum must not exceed maximum");
            }
            if ((minimum != null || maximum != null) && mode == null) {
                throw new IllegalArgumentException("Cost mode is required when an amount exists");
            }
        }
    }

    public record BudgetSummary(
            Long estimatedTotalMin,
            Long estimatedTotalMax,
            Long estimatedPerPersonMin,
            Long estimatedPerPersonMax,
            int unknownCostItemCount) {

        public String currency() {
            return "JPY";
        }

        public static BudgetSummary empty() {
            return new BudgetSummary(null, null, null, null, 0);
        }
    }

    private static BudgetCost total(Integer min, Integer max) {
        return new BudgetCost(BudgetMode.TOTAL, min, max);
    }

    private static void testBoundaries(BudgetCost unknown) {
        check("空のプラン", calculate(1, List.of()), BudgetSummary.empty());
        check("未定だけ", calculate(2, List.of(unknown)), new BudgetSummary(null, null, null, null, 1));
        check("無料と未定", calculate(2, List.of(total(0, 0), unknown)),
                new BudgetSummary(0L, 0L, 0L, 0L, 1));
        check("上限のみの費用を含む", calculate(2, List.of(total(1000, 2000), total(null, 600))),
                new BudgetSummary(null, 2600L, null, 1300L, 0));
        check("端数切り上げ", calculate(3, List.of(total(1000, 2001))),
                new BudgetSummary(1000L, 2001L, 334L, 667L, 0));
        var max = new BudgetCost(BudgetMode.PER_PERSON, Integer.MAX_VALUE, Integer.MAX_VALUE);
        long expected = 20L * 100 * Integer.MAX_VALUE;
        check("集計時の桁あふれ防止", calculate(20, Collections.nCopies(100, max)),
                new BudgetSummary(expected, expected, expected / 20, expected / 20, 0));
        rejects(() -> calculate(0, List.of()));
        rejects(() -> calculate(21, List.of()));
        rejects(() -> calculate(1, Collections.nCopies(101, unknown)));
        rejects(() -> total(-1, 0));
        rejects(() -> total(2, 1));
        rejects(() -> new BudgetCost(null, 0, 0));
    }

    private static void check(String name, BudgetSummary actual, BudgetSummary expected) {
        if (!expected.equals(actual)) {
            throw new AssertionError(name + ": expected " + expected + " but got " + actual);
        }
    }

    private static void rejects(Runnable operation) {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected IllegalArgumentException");
    }
}
