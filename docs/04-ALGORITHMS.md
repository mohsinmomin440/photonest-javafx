# 04. Algorithms

Colours are 0..1 in formulas and 0..255 in code. Round to nearest, then clamp. Edge pixels: clamp coordinates unless stated.

## 1. Alpha compositing
Source `s` over backdrop `b`, both straight alpha:
```
as = sourceAlpha * layerOpacity * mask
ao = as + ab * (1 - as)
if ao == 0: result = 0 (fully transparent)
Co = [ as*(1-ab)*Cs + as*ab*B(Cb, Cs) + (1-as)*ab*Cb ] / ao
```
`B` is the blend function. Normal: `B = Cs`. Fast paths: skip when `as == 0`; copy when Normal and `as == 1`.

Composite of a document, for each pixel in the dirty rect:
```
acc = transparent
for layer from bottom to top:
    skip if invisible or opacity is 0
    Raster/Text : acc = over(acc, layer pixel at (x - offsetX, y - offsetY))
    Adjustment  : c = adjust(acc.rgb); acc.rgb = lerp(acc.rgb, c, opacity * mask); alpha unchanged
    Group       : composite children into an empty buffer, then blend that buffer as one layer (isolated)
    clipped     : multiply the source alpha by the alpha of the base layer (nearest unclipped layer below, in the same group)
```
If the clipping base is hidden, its clipped layers are hidden too.

## 2. Blend modes: B(cb, cs)
| Mode | Formula |
|---|---|
| Normal | cs |
| Multiply | cb*cs |
| Screen | cb + cs - cb*cs |
| Overlay | HardLight(cs, cb), arguments swapped |
| Darken | min(cb, cs) |
| Lighten | max(cb, cs) |
| Color dodge | cb==0 ? 0 : cs==1 ? 1 : min(1, cb/(1-cs)) |
| Color burn | cb==1 ? 1 : cs==0 ? 0 : 1 - min(1, (1-cb)/cs) |
| Hard light | cs<=0.5 ? 2*cb*cs : Screen(cb, 2cs-1) |
| Soft light | cs<=0.5 ? cb - (1-2cs)*cb*(1-cb) : cb + (2cs-1)*(D(cb)-cb) |
| Difference | abs(cb - cs) |
| Exclusion | cb + cs - 2*cb*cs |

`D(x) = x<=0.25 ? ((16x-12)x+4)x : sqrt(x)`.

## 3. Brush stroke
1. On press: allocate `coverage`, a float per pixel, for the touched area (grow as needed, or use tiles). Save original pixels before they are first changed.
2. Place dabs along the path every `max(1, 0.15 * diameter)` px. Carry the remaining distance over to the next segment, so spacing is even at any mouse speed.
3. Dab shape, with `d` = distance to the centre / radius:
   `a = 1` if `d <= hardness`; `0` if `d >= 1`; otherwise `t = (1-d)/(1-hardness)`, `a = t*t*(3-2t)`. For hardness 1 use a one-pixel anti-aliased edge: `clamp(radius - distance + 0.5, 0, 1)`.
4. Accumulate: `cov = cov + (1 - cov) * a * flow`.
5. Pixel result, always from the **original** pixel: `strength = cov * opacity * selection`.
   - Brush: composite the colour over the original with alpha `strength`.
   - Eraser: `alpha = originalAlpha * (1 - strength)`.
   
   One stroke can therefore never exceed the chosen opacity.
6. On release: create a `PixelPatchEdit` for the united dirty rect and call `history.pushApplied`.

Painting outside a raster layer's bounds first enlarges it to cover the document. That enlargement is part of the same undo step.

Mask painting is the same, but targets the mask with the luminance of the colour.

## 4. Applying results through a selection
`m = selection / 255`. Interpolate **premultiplied** values, then convert back:
`out = original*(1-m) + filtered*m`. With no selection, use the filtered image directly.

## 5. Flood fill (wand, bucket)
Scanline method with an explicit `int` stack and a visited bitmap. No recursion.
```
matches(p) = max(|dR|, |dG|, |dB|, |dA|) <= tolerance   compared with the START pixel; two fully transparent pixels always match
push seed
while stack not empty:
    pop; go left and right while matching and unvisited; mark the span
    push one seed for every matching run in the rows above and below the span
```
Non-contiguous: test every pixel. Bucket: turn the mask into a fill, limited by the selection.

## 6. Selections
- Add `max(a,b)`, subtract `min(a, 255-b)`, intersect `min(a,b)`, invert `255-a`. An empty result becomes "no pixels selected" and is reported; it must not silently mean "everything".
- Feather: Gaussian blur of the mask. Expand/contract by `r`: dilate/erode with a circle.
- Outline: for every pixel with value >= 128, emit an edge where the 4-neighbour is < 128. Join horizontal and vertical runs. Animate the dash offset. Recompute only when the selection changes.

## 7. Adjustments
Use a 256-entry LUT when a channel depends only on itself.
- Brightness `b` in -1..1 and contrast `c` in -1..1: `v' = (v - 0.5) * k + 0.5 + b`, with `k = c<0 ? 1+c : 1/(1 - min(c, 0.99))`.
- Exposure in stops: convert sRGB to linear, multiply by `2^e`, convert back.
- Grayscale: `0.2126R + 0.7152G + 0.0722B`. Threshold and the luminance histogram use the same weights.
- Hue/saturation: RGB to HSL; `h += dh` (wrap around); `s *= 1+ds`; lightness toward white or black; back to RGB.
- Levels: `t = clamp((v - inBlack)/(inWhite - inBlack))`; `out = outBlack + (outWhite - outBlack) * t^(1/gamma)`. Force `inWhite > inBlack`.
- Curves: monotone cubic (Fritsch-Carlson) through sorted points into a LUT. Two points on the diagonal must give the exact identity. Apply the channel curve, then the RGB curve.
- White balance: scale R and B for temperature, G for tint. Posterize: `round(v*(n-1))/(n-1)`.

Histogram: skip fully transparent pixels; count the selection only, if there is one.

## 8. Blur and convolution
**All blurs work on premultiplied values**, otherwise transparent edges get dark halos.
- Gaussian: radius `ceil(3*sigma)`, `w(i) = exp(-i^2 / (2*sigma^2))`, normalised; a horizontal then a vertical pass. For `sigma >= 8` use three running-sum box blurs, with sizes chosen to match sigma, so time does not depend on the radius.
- Unsharp mask: `v + amount * (v - blurred)` where `|v - blurred| >= threshold`.
- Motion: average samples along a line. Radial: average samples rotated around the centre.
- Median: 3x3 to 11x11 window with a moving histogram.
- Edge detect: Sobel on luminance, `sqrt(gx^2 + gy^2)`. Emboss: kernel `[-2 -1 0; -1 1 1; 0 1 2]`.
- Pixelate: premultiplied average of each block. Vignette: darken by smoothstep of the distance from the centre.
- Noise: seeded random generator, so preview and final result are the same.

Run rows in parallel. Preview at reduced size must scale pixel-based parameters (sigma, block size) by the same factor.

## 9. Transforms
Inverse mapping: for each destination pixel **centre** `(x+0.5, y+0.5)`, apply the inverse matrix, subtract 0.5 and sample. Interpolate premultiplied values. Outside the source is transparent.
- 90 degree rotations and flips copy pixels exactly; no interpolation.
- Downscale: area average. Upscale: bicubic (Catmull-Rom), clamped.
- Free transform: keep the original pixels while dragging, preview with bilinear, and commit once from the original.

## 10. Clone and healing
- Clone: `offset = source - firstDestination`; read from a snapshot taken at the start of the stroke, so the stroke never copies itself.
- Healing: on release, over the stroke region, solve for a smooth correction `h`: at the region border `h = destination - source`; inside, `h` = average of its 4 neighbours (Gauss-Seidel, up to 300 iterations or a change below 0.1). Result: `source + h`, mixed by the coverage. Limit the region to 512x512 per solve, and run bigger ones on a worker.

## 11. Dodge, burn, smudge
- Dodge: `v + (1-v)*strength*cov`. Burn: `v*(1 - strength*cov)`.
- Smudge: keep a buffer of the colours under the brush; at each dab mix `out = lerp(pixel, buffer, strength*a)`, then refresh the buffer from `out`.
