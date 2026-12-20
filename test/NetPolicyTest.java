package dev.layali.tv;
public class NetPolicyTest {
    static int pass=0, fail=0;
    static void ck(boolean c,String n){ if(c)pass++; else {fail++; System.out.println("FAIL "+n);} }
    public static void main(String[] a){
        ck(NetPolicy.deadlineExceeded(1000,1000),"deadline-eq");
        ck(!NetPolicy.deadlineExceeded(1000,999),"deadline-before");
        ck(NetPolicy.deadlineExceeded(0,5000,5000),"budget-eq");
        ck(NetPolicy.remainingMs(1000,400)==600,"remaining");
        ck(NetPolicy.parseRetryAfter("30",0)==30000,"ra-sec");
        ck(NetPolicy.parseRetryAfter("99999",0)==300000,"ra-clamp");
        ck(NetPolicy.parseRetryAfter(null,0)==-1,"ra-null");
        ck(NetPolicy.parseRetryAfter("garbage",0)==-1,"ra-bad");
        ck(NetPolicy.backoffMs(0,15000,300000,0)==15000,"bo0");
        ck(NetPolicy.backoffMs(1,15000,300000,0)==30000,"bo1");
        ck(NetPolicy.backoffMs(10,15000,300000,0)==300000,"bo-cap");
        ck(NetPolicy.sameOrigin("https://a.com/x","https://a.com/y"),"so-same");
        ck(!NetPolicy.sameOrigin("https://a.com/x","http://a.com/y"),"so-downgrade");
        ck(!NetPolicy.sameOrigin("https://a.com/x","https://b.com/y"),"so-host");
        ck(NetPolicy.sameOrigin("https://a.com:443/x","https://a.com/y"),"so-port");
        System.out.println("NetPolicyTest "+pass+"/"+(pass+fail));
        if(fail>0) System.exit(1);
    }
}
