package dev.layali.tv;
public class LicenceTest {
    static int pass, fail;
    static void check(String n, boolean ok) { if (ok) pass++; else { fail++; System.out.println("FAIL " + n); } }
    public static void main(String[] a) {
        check("not enforced = free", LicencePolicy.state(false,false,0,0)==LicencePolicy.State.FREE_BASICS);
        check("licensed", LicencePolicy.state(true,true,0,0)==LicencePolicy.State.LICENSED);
        check("trial day6", LicencePolicy.state(true,false,1000,1000+6L*86400000)==LicencePolicy.State.TRIAL);
        check("trial expired day8", LicencePolicy.state(true,false,1000,1000+8L*86400000)==LicencePolicy.State.EXPIRED);
        check("seats tv", LicencePolicy.seatAvailable(true,2,3) && !LicencePolicy.seatAvailable(true,3,0));
        check("seats phone", LicencePolicy.seatAvailable(false,3,2) && !LicencePolicy.seatAvailable(false,0,3));
        check("trial eligible", LicencePolicy.trialEligible(false,false,false,true));
        check("trial blocked device", !LicencePolicy.trialEligible(false,true,false,true));
        check("trial blocked wa", !LicencePolicy.trialEligible(false,false,false,false));
        System.out.println("LicenceTest: " + pass + " passed, " + fail + " failed");
        if (fail > 0) System.exit(1);
    }
}
