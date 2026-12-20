package dev.otectus.mcacrime.resource;

import dev.otectus.mcacrime.TestPaths;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards every block model against same-facing coplanar face overlaps (Z-fighting), such as desk
 * legs sharing outer/top planes with the apron or gallows posts overlapping crossbeams/pedestals.
 */
class BlockModelZFightingTest {

    private static final Path BLOCK_MODELS = TestPaths.resources("assets", "mcacrime",
            "models", "block");
    private static final double PLANE_EPS = 0.02;
    private static final double OVERLAP_EPS = 1e-4;

    private record FaceQuad(int elementIndex, String faceName, double nx, double ny, double nz, double planeDist,
                            double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {
    }

    @Test
    void noBlockModelHasCoplanarSameFacingOverlap() throws IOException {
        List<String> violations = new ArrayList<>();
        List<Path> modelFiles;
        try (Stream<Path> walk = Files.list(BLOCK_MODELS)) {
            modelFiles = walk.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
        assertTrue(!modelFiles.isEmpty(), "Expected block models under " + BLOCK_MODELS);

        for (Path file : modelFiles) {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonArray elements = root.getAsJsonArray("elements");
            if (elements == null || elements.isEmpty()) {
                continue;
            }
            List<FaceQuad> quads = new ArrayList<>();
            for (int idx = 0; idx < elements.size(); idx++) {
                JsonObject el = elements.get(idx).getAsJsonObject();
                JsonArray from = el.getAsJsonArray("from");
                JsonArray to = el.getAsJsonArray("to");
                double x0 = from.get(0).getAsDouble(), y0 = from.get(1).getAsDouble(), z0 = from.get(2).getAsDouble();
                double x1 = to.get(0).getAsDouble(), y1 = to.get(1).getAsDouble(), z1 = to.get(2).getAsDouble();
                JsonObject rot = el.has("rotation") ? el.getAsJsonObject("rotation") : null;
                JsonObject faces = el.getAsJsonObject("faces");
                if (faces == null) {
                    continue;
                }
                for (Map.Entry<String, JsonElement> entry : faces.entrySet()) {
                    FaceQuad quad = buildQuad(idx, entry.getKey(), x0, y0, z0, x1, y1, z1, rot);
                    if (quad != null) {
                        quads.add(quad);
                    }
                }
            }
            for (int i = 0; i < quads.size(); i++) {
                FaceQuad a = quads.get(i);
                for (int j = i + 1; j < quads.size(); j++) {
                    FaceQuad b = quads.get(j);
                    double dot = a.nx * b.nx + a.ny * b.ny + a.nz * b.nz;
                    if (dot > 0.9999 && Math.abs(a.planeDist - b.planeDist) < PLANE_EPS) {
                        int overlappingAxes = 0;
                        if (Math.min(a.maxX, b.maxX) - Math.max(a.minX, b.minX) > OVERLAP_EPS) overlappingAxes++;
                        if (Math.min(a.maxY, b.maxY) - Math.max(a.minY, b.minY) > OVERLAP_EPS) overlappingAxes++;
                        if (Math.min(a.maxZ, b.maxZ) - Math.max(a.minZ, b.minZ) > OVERLAP_EPS) overlappingAxes++;
                        if (overlappingAxes >= 2) {
                            violations.add(file.getFileName() + ": element #" + a.elementIndex + " (" + a.faceName
                                    + ") overlaps element #" + b.elementIndex + " (" + b.faceName + ")");
                        }
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), "Coplanar Z-fighting detected:\n" + String.join("\n", violations));
    }

    private static FaceQuad buildQuad(int idx, String face, double x0, double y0, double z0,
                                      double x1, double y1, double z1, JsonObject rot) {
        double[] normal;
        double[][] pts;
        switch (face) {
            case "down" -> {
                normal = new double[]{0, -1, 0};
                pts = new double[][]{{x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}, {x0, y0, z1}};
            }
            case "up" -> {
                normal = new double[]{0, 1, 0};
                pts = new double[][]{{x0, y1, z0}, {x1, y1, z0}, {x1, y1, z1}, {x0, y1, z1}};
            }
            case "north" -> {
                normal = new double[]{0, 0, -1};
                pts = new double[][]{{x0, y0, z0}, {x1, y0, z0}, {x1, y1, z0}, {x0, y1, z0}};
            }
            case "south" -> {
                normal = new double[]{0, 0, 1};
                pts = new double[][]{{x0, y0, z1}, {x1, y0, z1}, {x1, y1, z1}, {x0, y1, z1}};
            }
            case "west" -> {
                normal = new double[]{-1, 0, 0};
                pts = new double[][]{{x0, y0, z0}, {x0, y1, z0}, {x0, y1, z1}, {x0, y0, z1}};
            }
            case "east" -> {
                normal = new double[]{1, 0, 0};
                pts = new double[][]{{x1, y0, z0}, {x1, y1, z0}, {x1, y1, z1}, {x1, y0, z1}};
            }
            default -> {
                return null;
            }
        }
        if (rot != null && rot.has("angle") && rot.get("angle").getAsDouble() != 0.0) {
            String axis = rot.get("axis").getAsString();
            double rad = Math.toRadians(rot.get("angle").getAsDouble());
            JsonArray origin = rot.getAsJsonArray("origin");
            double ox = origin.get(0).getAsDouble();
            double oy = origin.get(1).getAsDouble();
            double oz = origin.get(2).getAsDouble();
            normal = rotate(normal, axis, rad, 0, 0, 0);
            for (int k = 0; k < pts.length; k++) {
                pts[k] = rotate(pts[k], axis, rad, ox, oy, oz);
            }
        }
        double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (double[] p : pts) {
            minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]);
            minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]);
            minZ = Math.min(minZ, p[2]); maxZ = Math.max(maxZ, p[2]);
        }
        double dist = normal[0] * pts[0][0] + normal[1] * pts[0][1] + normal[2] * pts[0][2];
        return new FaceQuad(idx, face, normal[0], normal[1], normal[2], dist, minX, maxX, minY, maxY, minZ, maxZ);
    }

    private static double[] rotate(double[] p, String axis, double rad, double ox, double oy, double oz) {
        double px = p[0] - ox, py = p[1] - oy, pz = p[2] - oz;
        double c = Math.cos(rad), s = Math.sin(rad);
        return switch (axis) {
            case "x" -> new double[]{px + ox, py * c - pz * s + oy, py * s + pz * c + oz};
            case "y" -> new double[]{px * c + pz * s + ox, py + oy, -px * s + pz * c + oz};
            case "z" -> new double[]{px * c - py * s + ox, px * s + py * c + oy, pz + oz};
            default -> p;
        };
    }
}
