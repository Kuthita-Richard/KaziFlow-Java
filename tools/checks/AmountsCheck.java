// How typed amounts are read. Every expectation written by hand.
import com.kaziflow.utils.Amounts;

public class AmountsCheck {
    static int pass, fail;
    static void eq(String in, Double want) {
        Double got = Amounts.parse(in);
        boolean ok = want == null ? got == null : got != null && Math.abs(got - want) < 1e-9;
        System.out.println((ok ? "PASS " : "FAIL ") + "parse(" + (in == null ? "null" : "\"" + in + "\"") + ") = " + want + (ok ? "" : "  but got " + got));
        if (ok) pass++; else fail++;
    }
    public static void main(String[] a) {
        // accepted
        eq("10000", 10000.0); eq("0", 0.0); eq("10000.5", 10000.5); eq("  10000  ", 10000.0);
        eq("10,000", 10000.0);            // the case that matters: thousands, NOT 10.0
        eq("10,000.50", 10000.5); eq("1,234,567", 1234567.0); eq("999", 999.0); eq("100,000", 100000.0);
        eq("10 000", 10000.0); eq("10\u00A0000", 10000.0); eq("10'000", 10000.0);
        eq("KES 10,000", 10000.0); eq("kes10,000", 10000.0); eq("Ksh 10,000", 10000.0); eq("KSh10,000.25", 10000.25); eq("10,000 KES", 10000.0); eq("10000 ksh", 10000.0);
        eq("2,5", 2.5); eq("12,50", 12.5); eq("0,5", 0.5); eq("10,00", 10.0);
        eq("1.234,56", 1234.56); eq("1,234.56", 1234.56); eq("1.234.567,89", 1234567.89); eq("1,234,567.89", 1234567.89);
        eq("-5", -5.0); eq("-10,000", -10000.0); eq("-KES 10,000", -10000.0);
        // refused
        eq(null, null); eq("", null); eq("   ", null); eq("abc", null); eq("KES", null);
        eq("1,2345", null); eq("1,00,000", null); eq("12,3456", null); eq("1,2,3", null);
        eq("1.2.3", null); eq(".5", null); eq("5.", null); eq("1e5", null); eq("NaN", null); eq("Infinity", null); eq("-Infinity", null);
        eq("1,234.56.78", null); eq("1.2.3,4", null); eq("12,34.5", null); eq("1,23.45", null); eq("1.234,5.6", null); eq("1,234.", null); eq("\u0661\u0660\u0660", null); eq("10,000,", null); eq(",5", null); eq("10..5", null); eq("0x10", null); eq("9".repeat(400), null); eq("1,234.5a", null); eq("1,234.", null);
        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
