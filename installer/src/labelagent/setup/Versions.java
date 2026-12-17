package labelagent.setup;

/** Comparação de versões "1.2.0". Qualquer coisa que não seja número (ex.: "dev") conta como mais antiga. */
final class Versions {

    private Versions() {}

    static int compare(String a, String b) {
        int[] va = parse(a);
        int[] vb = parse(b);
        for (int i = 0; i < 3; i++) {
            if (va[i] != vb[i]) {
                return Integer.compare(va[i], vb[i]);
            }
        }
        return 0;
    }

    private static int[] parse(String v) {
        int[] out = {-1, -1, -1};
        if (v == null) {
            return out;
        }
        String[] parts = v.trim().replaceFirst("^v", "").split("\\.");
        for (int i = 0; i < 3 && i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9].*$", ""));
            } catch (NumberFormatException e) {
                return new int[] {-1, -1, -1};
            }
        }
        for (int i = parts.length; i < 3; i++) {
            out[i] = 0;
        }
        return out;
    }
}
