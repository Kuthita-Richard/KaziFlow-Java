// The shared CSV writer (utils.Csv): BOM + UTF-8, quoting, locale-safe numbers, formula-injection defence. Pure JDK.
import com.kaziflow.utils.Csv;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

public class CsvCheck {
    static int pass, fail;
    static void check(String n, boolean ok) { System.out.println((ok ? "PASS " : "FAIL ") + n); if (ok) pass++; else fail++; }

    public static void main(String[] a) throws Exception {
        Locale.setDefault(Locale.GERMANY);       // decimal comma: numbers must still be written with a dot
        check("injection: a leading = or @ is neutralised with an apostrophe", Csv.cell("=HYPERLINK(\"http://x\")").startsWith("\"'=HYPERLINK") && Csv.cell("@SUM(A1)").equals("'@SUM(A1)"));
        check("injection: a tab or carriage return at the start is neutralised", Csv.cell("\t1").startsWith("'") && Csv.cell("\r1").startsWith("\"'"));
        check("injection: +/- followed by a letter is neutralised", Csv.cell("-cmd").equals("'-cmd") && Csv.cell("+cmd").equals("'+cmd"));
        check("a phone number (+254…) and negative numbers keep their value", Csv.cell("+254 712 345 678").equals("+254 712 345 678") && Csv.cell("-5").equals("-5") && Csv.cell("-.5").equals("-.5") && Csv.cell("+2547").equals("+2547"));
        check("quoting: commas, quotes and newlines are wrapped, quotes doubled", Csv.cell("a,b").equals("\"a,b\"") && Csv.cell("say \"hi\"").equals("\"say \"\"hi\"\"\"") && Csv.cell("l1\nl2").equals("\"l1\nl2\""));
        check("plain text, empty and null stay as they are", Csv.cell("Kamau").equals("Kamau") && Csv.cell("").equals("") && Csv.cell((String) null).equals(""));
        check("numbers: decimals are written with two places and a DOT even under a German locale; integers as they are; null is empty",
                Csv.cell((Object) 1234.5).equals("1234.50") && Csv.cell((Object) 0.005).equals("0.01") && Csv.cell((Object) 3).equals("3") && Csv.cell((Object) 7L).equals("7") && Csv.cell((Object) null).equals("") && Csv.cell((Object) 2.5f).equals("2.50"));
        check("Object cells delegate to the text rules (a String object is escaped too)", Csv.cell((Object) "=1+1").equals("'=1+1") && Csv.cell((Object) "a,b").equals("\"a,b\""));
        File f = File.createTempFile("csvcheck", ".csv");
        Csv.write(f, List.of("Name", "Amount", "Note"), List.of(Arrays.asList("Wanjiru — Kasarani", 1500.0, "ok"), Arrays.asList("=EVIL()", 7, null), Arrays.asList("Ngũgĩ, Jr", 0.5, "say \"hi\"")));
        byte[] raw = Files.readAllBytes(f.toPath());
        check("the file starts with the UTF-8 byte-order mark (Excel needs it)", raw.length > 3 && (raw[0] & 0xFF) == 0xEF && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF);
        String text = new String(raw, StandardCharsets.UTF_8).substring(1);
        List<String> lines = Arrays.asList(text.split("\\R"));
        check("header and rows are written exactly (non-ASCII intact, injection and quoting applied, nulls empty)",
                lines.equals(List.of("Name,Amount,Note", "Wanjiru — Kasarani,1500.00,ok", "'=EVIL(),7,", "\"Ngũgĩ, Jr\",0.50,\"say \"\"hi\"\"\"")));
        check("no stray BOM or decimal comma anywhere in the body", !text.contains("\uFEFF") && !text.contains("1500,00"));
        f.delete();
        System.out.println(pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
