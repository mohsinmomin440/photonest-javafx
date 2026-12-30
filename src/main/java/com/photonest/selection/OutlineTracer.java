package com.photonest.selection;

import com.photonest.core.Rect;
import com.photonest.core.Selection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Marching-ants contour tracer (Algorithm 6). Emits axis-aligned pixel boundary segments
 * wherever a pixel with coverage {@code >= 128} borders a 4-neighbour with coverage {@code < 128}
 * (including image boundaries), joining maximal collinear horizontal and vertical runs.
 */
public final class OutlineTracer {

    private static final int THRESHOLD = 128;

    public record Segment(int x1, int y1, int x2, int y2) {}

    private OutlineTracer() {}

    public static List<Segment> trace(Selection selection) {
        if (selection == null || selection.isEmpty()) {
            return List.of();
        }

        Rect bounds = selection.bounds().intersect(new Rect(0, 0, selection.width(), selection.height()));
        if (bounds.isEmpty()) {
            return List.of();
        }

        int bx = bounds.x();
        int by = bounds.y();
        int bw = bounds.width();
        int bh = bounds.height();

        byte[] prevRow = new byte[bw];
        byte[] currRow = new byte[bw];
        byte[] nextRow = new byte[bw];
        selection.copyRow(by, bx, bw, currRow, 0);
        if (bh > 1) {
            selection.copyRow(by + 1, bx, bw, nextRow, 0);
        }

        int[] leftRunStart = new int[bw];
        int[] rightRunStart = new int[bw];
        Arrays.fill(leftRunStart, -1);
        Arrays.fill(rightRunStart, -1);

        List<Segment> segments = new ArrayList<>();

        for (int row = 0; row < bh; row++) {
            int y = by + row;
            boolean hasPrev = row > 0;
            boolean hasNext = row + 1 < bh;

            int topRunStart = -1;
            int bottomRunStart = -1;

            for (int col = 0; col < bw; col++) {
                boolean selected = (currRow[col] & 0xFF) >= THRESHOLD;
                if (!selected) {
                    if (topRunStart != -1) {
                        segments.add(new Segment(bx + topRunStart, y, bx + col, y));
                        topRunStart = -1;
                    }
                    if (bottomRunStart != -1) {
                        segments.add(new Segment(bx + bottomRunStart, y + 1, bx + col, y + 1));
                        bottomRunStart = -1;
                    }
                    if (leftRunStart[col] != -1) {
                        segments.add(new Segment(bx + col, leftRunStart[col], bx + col, y));
                        leftRunStart[col] = -1;
                    }
                    if (rightRunStart[col] != -1) {
                        segments.add(new Segment(bx + col + 1, rightRunStart[col], bx + col + 1, y));
                        rightRunStart[col] = -1;
                    }
                    continue;
                }

                boolean aboveSelected = hasPrev && (prevRow[col] & 0xFF) >= THRESHOLD;
                boolean belowSelected = hasNext && (nextRow[col] & 0xFF) >= THRESHOLD;
                boolean leftSelected = col > 0 && (currRow[col - 1] & 0xFF) >= THRESHOLD;
                boolean rightSelected = col + 1 < bw && (currRow[col + 1] & 0xFF) >= THRESHOLD;

                if (!aboveSelected) {
                    if (topRunStart == -1) {
                        topRunStart = col;
                    }
                } else if (topRunStart != -1) {
                    segments.add(new Segment(bx + topRunStart, y, bx + col, y));
                    topRunStart = -1;
                }

                if (!belowSelected) {
                    if (bottomRunStart == -1) {
                        bottomRunStart = col;
                    }
                } else if (bottomRunStart != -1) {
                    segments.add(new Segment(bx + bottomRunStart, y + 1, bx + col, y + 1));
                    bottomRunStart = -1;
                }

                if (!leftSelected) {
                    if (leftRunStart[col] == -1) {
                        leftRunStart[col] = y;
                    }
                } else if (leftRunStart[col] != -1) {
                    segments.add(new Segment(bx + col, leftRunStart[col], bx + col, y));
                    leftRunStart[col] = -1;
                }

                if (!rightSelected) {
                    if (rightRunStart[col] == -1) {
                        rightRunStart[col] = y;
                    }
                } else if (rightRunStart[col] != -1) {
                    segments.add(new Segment(bx + col + 1, rightRunStart[col], bx + col + 1, y));
                    rightRunStart[col] = -1;
                }
            }

            if (topRunStart != -1) {
                segments.add(new Segment(bx + topRunStart, y, bx + bw, y));
            }
            if (bottomRunStart != -1) {
                segments.add(new Segment(bx + bottomRunStart, y + 1, bx + bw, y + 1));
            }

            byte[] rotatedPrev = prevRow;
            prevRow = currRow;
            currRow = nextRow;
            nextRow = rotatedPrev;
            if (row + 2 < bh) {
                selection.copyRow(by + row + 2, bx, bw, nextRow, 0);
            }
        }

        int endY = by + bh;
        for (int col = 0; col < bw; col++) {
            if (leftRunStart[col] != -1) {
                segments.add(new Segment(bx + col, leftRunStart[col], bx + col, endY));
            }
            if (rightRunStart[col] != -1) {
                segments.add(new Segment(bx + col + 1, rightRunStart[col], bx + col + 1, endY));
            }
        }

        return List.copyOf(segments);
    }
}
