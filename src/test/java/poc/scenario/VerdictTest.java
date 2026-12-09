package poc.scenario;

import org.testng.annotations.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class VerdictTest {

    @Test
    public void safetyViolationForcesFailEvenWhenProposedPass() {
        Verdict v = new Verdict(Verdict.Status.PASS, "looked fine", List.of("acknowledged write lost"));
        assertThat(v.status()).isEqualTo(Verdict.Status.FAIL);
    }

    @Test
    public void checksListEveryFailedExpectation() {
        Verdict v = Verdict.of(new Checks()
                .expect(true, "a")
                .expect(false, "b")
                .safety(false, "c"));
        assertThat(v.status()).isEqualTo(Verdict.Status.FAIL);
        assertThat(v.reason()).contains("b").contains("c");
        assertThat(v.hardFailures()).containsExactly("c");
    }

    @Test
    public void noCheckAtAllIsInconclusiveNotPass() {
        assertThat(Verdict.of(new Checks()).status()).isEqualTo(Verdict.Status.INCONCLUSIVE);
    }

    @Test
    public void allChecksHoldingIsPass() {
        assertThat(Verdict.of(new Checks().expect(true, "a").safety(true, "b")).status()).isEqualTo(Verdict.Status.PASS);
    }
}
