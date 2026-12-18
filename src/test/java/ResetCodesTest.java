public final class ResetCodesTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Reset code test failed");
    }
    public static void main(String[] args) {
        var codes = new ResetCodes();
        var user = new ResetCodes.Account(7, 42);
        check(codes.reserve("a",0) && !codes.reserve("a",1) && codes.reserve("a",60_000));
        String code = codes.issue("a",user,0);
        check(code.matches("[0-9]{8}") && codes.consume("b",code,1)==null);
        check(user.equals(codes.consume("a",code,1)) && codes.consume("a",code,2)==null);
        code = codes.issue("a",user,0);
        check(codes.consume("a",code,900_000)==null);
        code = codes.issue("a",user,0);
        for (int i=0;i<5;i++) check(codes.consume("a","wrong",i)==null);
        check(codes.consume("a",code,6)==null);
        code = codes.issue("a",user,0);
        codes.discard("a",code);
        check(codes.consume("a",code,1)==null);
        System.out.println("Fluppy reset code self-test OK");
    }
}
