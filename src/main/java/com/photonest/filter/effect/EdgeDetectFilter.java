package com.photonest.filter.effect;

import com.photonest.core.CancelToken;
import com.photonest.core.PixelImage;
import com.photonest.filter.Filter;
import com.photonest.filter.FilterRegistry;
import com.photonest.filter.ParamSpec;
import com.photonest.filter.blur.BlurSupport;
import java.util.List;
import java.util.Objects;

/**
 * Sobel edge-detection filter (Algorithm 8).
 *
 * <p>Computes Sobel horizontal and vertical gradients on alpha-weighted (premultiplied) Rec.709
 * luminance with edge clamping and writes {@code clamp(round(sqrt(gx^2 + gy^2)), 0, 255)} as
 * grayscale while preserving source alpha.
 */
public final class EdgeDetectFilter implements Filter<ParamSpec.NoParams> {

    public static final String ID = "filter.edge_detect";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String displayName() {
        return "Edge Detect";
    }

    @Override
    public ParamSpec.NoParams defaults() {
        return ParamSpec.NoParams.INSTANCE;
    }

    public List<ParamSpec> paramSpecs() {
        return List.of();
    }

    public FilterRegistry.ParamCodec<ParamSpec.NoParams> codec() {
        return FilterRegistry.ParamCodec.NONE;
    }

    @Override
    public PixelImage apply(PixelImage src, ParamSpec.NoParams params, CancelToken token) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(params, "params");
        CancelToken effective = BlurSupport.effectiveToken(token);
        effective.throwIfCancelled();

        int w = src.width();
        int h = src.height();
        int[] srcData = src.data();
        float[] lum = new float[w * h];

        BlurSupport.forEachRow(w, h, effective, y -> {
            int rowBase = y * w;
            for (int x = 0; x < w; x++) {
                int argb = srcData[rowBase + x];
                int a = (argb >>> 24) & 0xFF;
                if (a != 0) {
                    double l = 0.2126 * ((argb >>> 16) & 0xFF)
                            + 0.7152 * ((argb >>> 8) & 0xFF)
                            + 0.0722 * (argb & 0xFF);
                    lum[rowBase + x] = (float) (a == 255 ? l : l * (a / 255.0));
                }
            }
        });

        PixelImage out = new PixelImage(w, h);
        int[] dstData = out.data();

        BlurSupport.forEachRow(w, h, effective, y -> {
            int rowBase = y * w;
            int ym = Math.max(y - 1, 0) * w;
            int yc = y * w;
            int yp = Math.min(y + 1, h - 1) * w;

            for (int x = 0; x < w; x++) {
                int idx = rowBase + x;
                int a = (srcData[idx] >>> 24) & 0xFF;
                if (a == 0) {
                    dstData[idx] = 0;
                    continue;
                }
                int xm = Math.max(x - 1, 0);
                int xp = Math.min(x + 1, w - 1);

                float l00 = lum[ym + xm];
                float l10 = lum[ym + x];
                float l20 = lum[ym + xp];
                float l01 = lum[yc + xm];
                float l21 = lum[yc + xp];
                float l02 = lum[yp + xm];
                float l12 = lum[yp + x];
                float l22 = lum[yp + xp];

                double gx = -l00 + l20 - 2.0 * l01 + 2.0 * l21 - l02 + l22;
                double gy = -l00 - 2.0 * l10 - l20 + l02 + 2.0 * l12 + l22;
                int mag = Math.clamp(Math.round(Math.hypot(gx, gy)), 0, 255);
                dstData[idx] = (a << 24) | (mag << 16) | (mag << 8) | mag;
            }
        });
        return out;
    }
}
