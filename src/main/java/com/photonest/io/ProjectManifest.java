package com.photonest.io;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.util.List;
import java.util.Map;

/**
 * Explicit Jackson DTOs for {@code manifest.json} inside {@code .pnest} project archives.
 * Never uses polymorphic default typing.
 */
final class ProjectManifest {

    static final int CURRENT_FORMAT_VERSION = 1;
    static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    record Manifest(
            int formatVersion,
            int width,
            int height,
            String activeLayerId,
            String selectionEntry,
            List<LayerEntry> layers,
            List<Map<String, Object>> guides) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TextSpecDto(
            String text,
            String fontFamily,
            double fontSize,
            int argb,
            boolean bold,
            boolean italic,
            String alignment) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LayerStyleDto(
            boolean dropShadowEnabled,
            int shadowColorArgb,
            double shadowOpacity,
            int shadowOffsetX,
            int shadowOffsetY,
            int shadowRadius,
            boolean strokeEnabled,
            int strokeColorArgb,
            int strokeSize,
            boolean glowEnabled,
            int glowColorArgb,
            double glowOpacity,
            int glowRadius) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LayerEntry(
            String type,
            String id,
            String name,
            boolean visible,
            boolean locked,
            double opacity,
            String blendMode,
            boolean clipped,
            String maskEntry,
            boolean maskEnabled,
            String imageEntry,
            Integer offsetX,
            Integer offsetY,
            String filterId,
            Map<String, Object> parameters,
            Boolean expanded,
            List<LayerEntry> children,
            TextSpecDto textSpec,
            LayerStyleDto style) {

        static LayerEntry raster(
                String id,
                String name,
                boolean visible,
                boolean locked,
                double opacity,
                String blendMode,
                boolean clipped,
                String maskEntry,
                boolean maskEnabled,
                String imageEntry,
                int offsetX,
                int offsetY) {
            return new LayerEntry(
                    "raster",
                    id,
                    name,
                    visible,
                    locked,
                    opacity,
                    blendMode,
                    clipped,
                    maskEntry,
                    maskEnabled,
                    imageEntry,
                    offsetX,
                    offsetY,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
        }

        static LayerEntry adjustment(
                String id,
                String name,
                boolean visible,
                boolean locked,
                double opacity,
                String blendMode,
                boolean clipped,
                String maskEntry,
                boolean maskEnabled,
                String filterId,
                Map<String, Object> parameters) {
            return new LayerEntry(
                    "adjustment",
                    id,
                    name,
                    visible,
                    locked,
                    opacity,
                    blendMode,
                    clipped,
                    maskEntry,
                    maskEnabled,
                    null,
                    null,
                    null,
                    filterId,
                    parameters,
                    null,
                    null,
                    null,
                    null);
        }

        static LayerEntry group(
                String id,
                String name,
                boolean visible,
                boolean locked,
                double opacity,
                String blendMode,
                boolean clipped,
                String maskEntry,
                boolean maskEnabled,
                boolean expanded,
                List<LayerEntry> children) {
            return new LayerEntry(
                    "group",
                    id,
                    name,
                    visible,
                    locked,
                    opacity,
                    blendMode,
                    clipped,
                    maskEntry,
                    maskEnabled,
                    null,
                    null,
                    null,
                    null,
                    null,
                    expanded,
                    children,
                    null,
                    null);
        }

        static LayerEntry text(
                String id,
                String name,
                boolean visible,
                boolean locked,
                double opacity,
                String blendMode,
                boolean clipped,
                String maskEntry,
                boolean maskEnabled,
                String imageEntry,
                int offsetX,
                int offsetY,
                TextSpecDto textSpec) {
            return new LayerEntry(
                    "text",
                    id,
                    name,
                    visible,
                    locked,
                    opacity,
                    blendMode,
                    clipped,
                    maskEntry,
                    maskEnabled,
                    imageEntry,
                    offsetX,
                    offsetY,
                    null,
                    null,
                    null,
                    null,
                    textSpec,
                    null);
        }

        LayerEntry withStyle(LayerStyleDto style) {
            return new LayerEntry(
                    type, id, name, visible, locked, opacity, blendMode, clipped,
                    maskEntry, maskEnabled, imageEntry, offsetX, offsetY,
                    filterId, parameters, expanded, children, textSpec, style);
        }
    }

    private ProjectManifest() {}
}
