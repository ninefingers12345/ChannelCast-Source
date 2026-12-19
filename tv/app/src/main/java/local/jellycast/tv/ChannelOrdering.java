package local.jellycast.tv;

final class ChannelOrdering {
    private ChannelOrdering() {}

    static int compareNames(String left, String right) {
        int a = 0, b = 0;
        while (a < left.length() && b < right.length()) {
            char x = left.charAt(a), y = right.charAt(b);
            if (digit(x) && digit(y)) {
                int endA = a, endB = b;
                while (endA < left.length() && digit(left.charAt(endA))) endA++;
                while (endB < right.length() && digit(right.charAt(endB))) endB++;
                int firstA = a, firstB = b;
                while (firstA < endA - 1 && left.charAt(firstA) == '0') firstA++;
                while (firstB < endB - 1 && right.charAt(firstB) == '0') firstB++;
                int length = Integer.compare(endA - firstA, endB - firstB);
                if (length != 0) return length;
                while (firstA < endA) {
                    int value = Character.compare(left.charAt(firstA++), right.charAt(firstB++));
                    if (value != 0) return value;
                }
                a = endA;
                b = endB;
            } else {
                int value = Character.compare(Character.toLowerCase(x), Character.toLowerCase(y));
                if (value != 0) return value;
                a++;
                b++;
            }
        }
        return Integer.compare(left.length() - a, right.length() - b);
    }

    private static boolean digit(char value) { return value >= '0' && value <= '9'; }
}
