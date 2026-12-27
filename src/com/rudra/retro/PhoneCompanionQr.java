package com.rudra.retro;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Small local QR encoder for the companion's one-time LAN pairing URL (QR versions 3-L, 4-L, 5-L, byte mode). */
final class PhoneCompanionQr {
    private PhoneCompanionQr() {}

    static Bitmap make(String text, int requestedPixels) {
        if (text == null || text.isEmpty()) return null;
        byte[] payload = text.getBytes(StandardCharsets.UTF_8);
        int size, dataCodewords, eccCodewords;
        if (payload.length <= 53) {
            size = 29; dataCodewords = 55; eccCodewords = 15; // Version 3-L
        } else if (payload.length <= 78) {
            size = 33; dataCodewords = 80; eccCodewords = 20; // Version 4-L
        } else if (payload.length <= 106) {
            size = 37; dataCodewords = 108; eccCodewords = 26; // Version 5-L
        } else {
            return null;
        }
        boolean[][] modules = encode(payload, size, dataCodewords, eccCodewords);
        int quiet = 4, modulesWithQuiet = size + quiet * 2;
        int scale = Math.max(1, requestedPixels / modulesWithQuiet);
        Bitmap bitmap = Bitmap.createBitmap(modulesWithQuiet * scale, modulesWithQuiet * scale, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(); paint.setColor(Color.BLACK); paint.setAntiAlias(false);
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            if (modules[y][x]) canvas.drawRect((x + quiet) * scale, (y + quiet) * scale,
                    (x + quiet + 1) * scale, (y + quiet + 1) * scale, paint);
        }
        return bitmap;
    }

    private static boolean[][] encode(byte[] payload, int size, int dataCodewords, int eccCodewords) {
        List<Integer> bits = new ArrayList<>();
        append(bits, 0x4, 4); // byte mode
        append(bits, payload.length, 8);
        for (byte b : payload) append(bits, b & 255, 8);
        int capacity = dataCodewords * 8;
        for (int i = 0; i < Math.min(4, capacity - bits.size()); i++) bits.add(0);
        while ((bits.size() & 7) != 0) bits.add(0);
        List<Integer> data = new ArrayList<>();
        for (int i = 0; i < bits.size(); i += 8) {
            int value = 0; for (int j = 0; j < 8; j++) value = (value << 1) | bits.get(i + j);
            data.add(value);
        }
        for (int pad = 0; data.size() < dataCodewords; pad++) data.add((pad & 1) == 0 ? 0xEC : 0x11);
        int[] divisor = reedSolomonDivisor(eccCodewords);
        int[] remainder = reedSolomonRemainder(data, divisor);
        List<Integer> codewords = new ArrayList<>(dataCodewords + eccCodewords);
        codewords.addAll(data);
        for (int value : remainder) codewords.add(value);

        boolean[][] matrix = new boolean[size][size], function = new boolean[size][size];
        finder(matrix, function, size, 0, 0);
        finder(matrix, function, size, size - 7, 0);
        finder(matrix, function, size, 0, size - 7);
        for (int i = 8; i < size - 8; i++) {
            setFunction(matrix, function, size, i, 6, (i & 1) == 0);
            setFunction(matrix, function, size, 6, i, (i & 1) == 0);
        }
        alignment(matrix, function, size, size - 7, size - 7);
        reserveFormat(function, size);
        placeData(matrix, function, size, codewords);
        applyMask0(matrix, function, size);
        drawFormat(matrix, size);
        return matrix;
    }

    private static void append(List<Integer> bits, int value, int count) {
        for (int i = count - 1; i >= 0; i--) bits.add((value >>> i) & 1);
    }

    private static void finder(boolean[][] matrix, boolean[][] function, int size, int left, int top) {
        for (int dy = -1; dy <= 7; dy++) for (int dx = -1; dx <= 7; dx++) {
            int x = left + dx, y = top + dy;
            if (x < 0 || y < 0 || x >= size || y >= size) continue;
            boolean inside = dx >= 0 && dx <= 6 && dy >= 0 && dy <= 6;
            boolean dark = inside && (dx == 0 || dx == 6 || dy == 0 || dy == 6
                    || (dx >= 2 && dx <= 4 && dy >= 2 && dy <= 4));
            setFunction(matrix, function, size, x, y, dark);
        }
    }

    private static void alignment(boolean[][] matrix, boolean[][] function, int size, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++)
            setFunction(matrix, function, size, cx + dx, cy + dy,
                    Math.max(Math.abs(dx), Math.abs(dy)) != 1);
    }

    private static void setFunction(boolean[][] matrix, boolean[][] function, int size, int x, int y, boolean dark) {
        if (x < 0 || y < 0 || x >= size || y >= size) return;
        matrix[y][x] = dark; function[y][x] = true;
    }

    private static void reserveFormat(boolean[][] function, int size) {
        for (int i = 0; i <= 5; i++) function[i][8] = true;
        function[7][8] = true; function[8][8] = true; function[8][7] = true;
        for (int i = 9; i < 15; i++) function[8][14 - i] = true;
        for (int i = 0; i < 8; i++) function[8][size - 1 - i] = true;
        for (int i = 8; i < 15; i++) function[size - 15 + i][8] = true;
        function[size - 8][8] = true;
    }

    private static void drawFormat(boolean[][] matrix, int size) {
        int data = (1 << 3); // low error correction level, mask 0
        int rem = data;
        for (int i = 0; i < 10; i++) rem = (rem << 1) ^ (((rem >>> 9) & 1) * 0x537);
        int format = ((data << 10) | rem) ^ 0x5412;
        for (int i = 0; i <= 5; i++) matrix[i][8] = bit(format, i);
        matrix[7][8] = bit(format, 6); matrix[8][8] = bit(format, 7); matrix[8][7] = bit(format, 8);
        for (int i = 9; i < 15; i++) matrix[8][14 - i] = bit(format, i);
        for (int i = 0; i < 8; i++) matrix[8][size - 1 - i] = bit(format, i);
        for (int i = 8; i < 15; i++) matrix[size - 15 + i][8] = bit(format, i);
        matrix[size - 8][8] = true;
    }

    private static boolean bit(int value, int index) { return ((value >>> index) & 1) != 0; }

    private static void placeData(boolean[][] matrix, boolean[][] function, int size, List<Integer> codewords) {
        int bitIndex = 0; boolean upward = true;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right--;
            for (int vert = 0; vert < size; vert++) {
                int y = upward ? size - 1 - vert : vert;
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    if (function[y][x]) continue;
                    boolean dark = bitIndex < codewords.size() * 8
                            && ((codewords.get(bitIndex >>> 3) >>> (7 - (bitIndex & 7))) & 1) != 0;
                    // Mask is applied once, after all data modules have been placed.
                    matrix[y][x] = dark; bitIndex++;
                }
            }
            upward = !upward;
        }
    }

    private static void applyMask0(boolean[][] matrix, boolean[][] function, int size) {
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++)
            if (!function[y][x] && ((x + y) & 1) == 0) matrix[y][x] = !matrix[y][x];
    }

    private static int[] reedSolomonDivisor(int degree) {
        int[] result = new int[degree]; result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = multiply(result[j], root);
                if (j + 1 < degree) result[j] ^= result[j + 1];
            }
            root = multiply(root, 2);
        }
        return result;
    }

    private static int[] reedSolomonRemainder(List<Integer> data, int[] divisor) {
        int[] result = new int[divisor.length];
        for (int value : data) {
            int factor = value ^ result[0];
            System.arraycopy(result, 1, result, 0, result.length - 1);
            result[result.length - 1] = 0;
            for (int i = 0; i < result.length; i++) result[i] ^= multiply(divisor[i], factor);
        }
        return result;
    }

    private static int multiply(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ (((z >>> 7) & 1) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z & 255;
    }
}
