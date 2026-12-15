package com.intelliconf.tools;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.blend.BlendMode;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Standalone visual electronic seal tool for PDF documents.
 * This paints a seal image; it is not a certificate-backed digital signature.
 */
public final class ElectronicSealTool {
    private static final Color SEAL_RED = new Color(210, 22, 35);

    private ElectronicSealTool() {
    }

    public static void main(String[] args) {
        try {
            Config config = Config.parse(args);
            if ("generate".equals(config.command)) {
                writeSealPng(config);
            } else {
                stampPdf(config);
            }
        } catch (IllegalArgumentException ex) {
            System.err.println("Invalid arguments: " + ex.getMessage());
            printUsage();
            System.exit(2);
        } catch (Exception ex) {
            System.err.println("Stamping failed: " + safeMessage(ex));
            System.exit(1);
        }
    }

    private static void writeSealPng(Config config) throws IOException {
        requireText(config.name, "generate 模式必须提供 --name");
        Path output = requiredOutput(config);
        ensureParent(output);
        ImageIO.write(createSeal(config.name, config.centerText), "PNG", output.toFile());
        System.out.println("Seal image generated: " + output.toAbsolutePath());
    }

    private static void stampPdf(Config config) throws IOException {
        Path input = requiredExistingPdf(config);
        Path output = requiredOutput(config);
        if (input.toAbsolutePath().normalize().equals(output.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException("输入和输出文件不能相同");
        }
        byte[] sealBytes;
        if (config.sealImage != null) {
            Path image = Path.of(config.sealImage).toAbsolutePath().normalize();
            if (!Files.isRegularFile(image)) {
                throw new IllegalArgumentException("印章图片不存在：" + image);
            }
            sealBytes = Files.readAllBytes(image);
        } else {
            requireText(config.name, "未使用 --seal-image 时必须提供 --name");
            sealBytes = pngBytes(createSeal(config.name, config.centerText));
        }

        ensureParent(output);
        Path temporary = Files.createTempFile(output.toAbsolutePath().getParent(), "electronic-seal-", ".pdf");
        try (PDDocument document = Loader.loadPDF(input.toFile())) {
            if (document.getNumberOfPages() == 0) {
                throw new IllegalArgumentException("输入PDF没有页面");
            }
            PDImageXObject seal = PDImageXObject.createFromByteArray(document, sealBytes, "electronic-seal");
            int first;
            int last;
            if ("all".equalsIgnoreCase(config.page)) {
                first = 0;
                last = document.getNumberOfPages() - 1;
            } else if ("last".equalsIgnoreCase(config.page)) {
                first = last = document.getNumberOfPages() - 1;
            } else {
                int pageNumber = parseInt(config.page, "--page");
                if (pageNumber < 1 || pageNumber > document.getNumberOfPages()) {
                    throw new IllegalArgumentException("页码超出范围，PDF共 " + document.getNumberOfPages() + " 页");
                }
                first = last = pageNumber - 1;
            }

            for (int pageIndex = first; pageIndex <= last; pageIndex++) {
                PDPage page = document.getPage(pageIndex);
                float[] point = resolvePosition(page.getCropBox(), config);
                try (PDPageContentStream stream = new PDPageContentStream(document, page,
                        PDPageContentStream.AppendMode.APPEND, true, true)) {
                    PDExtendedGraphicsState state = new PDExtendedGraphicsState();
                    state.setNonStrokingAlphaConstant((float) config.opacity);
                    state.setBlendMode(BlendMode.MULTIPLY);
                    stream.saveGraphicsState();
                    stream.setGraphicsStateParameters(state);
                    stream.drawImage(seal, point[0], point[1], config.size, config.size);
                    stream.restoreGraphicsState();
                }
            }
            document.getDocumentInformation().setCustomMetadataValue("ElectronicSealType", "Visual stamp");
            document.getDocumentInformation().setCustomMetadataValue("ElectronicSealPages", config.page);
            try (var outputStream = Files.newOutputStream(temporary)) {
                document.save(outputStream);
            }
        }
        Files.move(temporary, output, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        System.out.println("PDF stamped: " + output.toAbsolutePath());
    }

    private static float[] resolvePosition(PDRectangle box, Config config) {
        float margin = 36f;
        float width = box.getWidth();
        float height = box.getHeight();
        float x;
        float y;
        switch (config.position.toLowerCase(Locale.ROOT)) {
            case "top-left" -> { x = margin; y = height - config.size - margin; }
            case "top-right" -> { x = width - config.size - margin; y = height - config.size - margin; }
            case "bottom-left" -> { x = margin; y = margin; }
            case "center" -> { x = (width - config.size) / 2; y = (height - config.size) / 2; }
            case "manual" -> {
                if (config.x == null || config.y == null) {
                    throw new IllegalArgumentException("manual 位置必须同时提供 --x 和 --y");
                }
                x = config.x;
                y = config.y;
            }
            case "bottom-right" -> { x = width - config.size - margin; y = margin; }
            default -> throw new IllegalArgumentException("不支持的位置：" + config.position);
        }
        x += box.getLowerLeftX();
        y += box.getLowerLeftY();
        if (x < box.getLowerLeftX() || y < box.getLowerLeftY()
                || x + config.size > box.getUpperRightX() || y + config.size > box.getUpperRightY()) {
            throw new IllegalArgumentException("印章超出页面范围，请调整位置、坐标或大小");
        }
        return new float[]{x, y};
    }

    private static BufferedImage createSeal(String name, String centerText) {
        int canvas = 800;
        BufferedImage image = new BufferedImage(canvas, canvas, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setComposite(AlphaComposite.Src);
            g.setColor(new Color(255, 255, 255, 0));
            g.fillRect(0, 0, canvas, canvas);
            g.setColor(SEAL_RED);
            g.setStroke(new BasicStroke(22f));
            g.drawOval(45, 45, 710, 710);
            g.setStroke(new BasicStroke(5f));
            g.drawOval(70, 70, 660, 660);

            Font arcFont = chooseFont(Font.BOLD, name.length() > 16 ? 48 : 60);
            drawArcText(g, name, arcFont, 400, 405, 275);
            drawStar(g, 400, 390, 112, 47);

            String text = centerText == null || centerText.isBlank() ? "电子专用章" : centerText.trim();
            Font centerFont = chooseFont(Font.BOLD, text.length() > 7 ? 48 : 58);
            g.setFont(centerFont);
            FontMetrics metrics = g.getFontMetrics();
            g.drawString(text, 400 - metrics.stringWidth(text) / 2, 625);
        } finally {
            g.dispose();
        }
        return image;
    }

    private static void drawArcText(Graphics2D g, String value, Font font, double cx, double cy, double radius) {
        String text = value.trim();
        if (text.isEmpty()) {
            return;
        }
        int[] characters = text.codePoints().toArray();
        double span = Math.min(205, Math.max(90, (characters.length - 1) * 12.8));
        double start = 270 - span / 2;
        double step = characters.length == 1 ? 0 : span / (characters.length - 1);
        g.setFont(font);
        for (int i = 0; i < characters.length; i++) {
            String character = new String(Character.toChars(characters[i]));
            double angle = Math.toRadians(start + step * i);
            double x = cx + radius * Math.cos(angle);
            double y = cy + radius * Math.sin(angle);
            AffineTransform previous = g.getTransform();
            g.translate(x, y);
            g.rotate(angle + Math.PI / 2);
            FontMetrics metrics = g.getFontMetrics();
            g.drawString(character, -metrics.stringWidth(character) / 2f, metrics.getAscent() / 2.8f);
            g.setTransform(previous);
        }
    }

    private static void drawStar(Graphics2D g, double cx, double cy, double outer, double inner) {
        java.awt.geom.Path2D path = new java.awt.geom.Path2D.Double();
        for (int i = 0; i < 10; i++) {
            double angle = Math.toRadians(-90 + i * 36);
            double radius = i % 2 == 0 ? outer : inner;
            double x = cx + radius * Math.cos(angle);
            double y = cy + radius * Math.sin(angle);
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        path.closePath();
        g.fill(path);
    }

    private static Font chooseFont(int style, int size) {
        for (String candidate : Arrays.asList("Microsoft YaHei", "SimSun", "Noto Sans CJK SC", "Dialog")) {
            if (Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames())
                    .contains(candidate)) {
                return new Font(candidate, style, size);
            }
        }
        return new Font(Font.SANS_SERIF, style, size);
    }

    private static byte[] pngBytes(BufferedImage image) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "PNG", output);
        return output.toByteArray();
    }

    private static Path requiredExistingPdf(Config config) {
        requireText(config.input, "stamp 模式必须提供 --input");
        Path path = Path.of(config.input).toAbsolutePath().normalize();
        if (!Files.isRegularFile(path) || !path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new IllegalArgumentException("输入PDF不存在或格式不正确：" + path);
        }
        return path;
    }

    private static Path requiredOutput(Config config) {
        requireText(config.output, "必须提供 --output");
        return Path.of(config.output).toAbsolutePath().normalize();
    }

    private static void ensureParent(Path path) throws IOException {
        Path parent = path.getParent();
        if (parent != null) Files.createDirectories(parent);
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(message);
    }

    private static int parseInt(String value, String option) {
        try { return Integer.parseInt(value); }
        catch (NumberFormatException ex) { throw new IllegalArgumentException(option + " 必须是整数"); }
    }

    private static String safeMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null) current = current.getCause();
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    private static void printUsage() {
        System.err.println("""
                Usage:
                  java -jar ElectronicSealTool.jar generate --output seal.png --name "Organization" [--center "Electronic Seal"]
                  java -jar ElectronicSealTool.jar stamp --input input.pdf --output stamped.pdf --name "Organization Name"
                       [--center "Electronic Seal"] [--seal-image seal.png] [--page last|all|number]
                       [--position bottom-right|bottom-left|top-right|top-left|center|manual]
                       [--x 100 --y 100] [--size 120] [--opacity 0.82]

                Coordinates use PDF points (1/72 inch), measured from the bottom-left corner.
                """);
    }

    private static final class Config {
        String command;
        String input;
        String output;
        String name;
        String centerText = "电子专用章";
        String sealImage;
        String page = "last";
        String position = "bottom-right";
        Float x;
        Float y;
        float size = 120f;
        double opacity = 0.82;

        static Config parse(String[] args) {
            if (args.length == 0 || "--help".equals(args[0]) || "-h".equals(args[0])) {
                printUsage();
                System.exit(0);
            }
            Config config = new Config();
            config.command = args[0].toLowerCase(Locale.ROOT);
            if (!"generate".equals(config.command) && !"stamp".equals(config.command)) {
                throw new IllegalArgumentException("第一个参数必须是 generate 或 stamp");
            }
            Map<String, String> values = new LinkedHashMap<>();
            for (int i = 1; i < args.length; i += 2) {
                if (!args[i].startsWith("--") || i + 1 >= args.length) {
                    throw new IllegalArgumentException("选项必须使用 --名称 值 的形式");
                }
                if (values.put(args[i], args[i + 1]) != null) {
                    throw new IllegalArgumentException("选项重复：" + args[i]);
                }
            }
            config.input = values.remove("--input");
            config.output = values.remove("--output");
            config.name = values.remove("--name");
            config.centerText = values.getOrDefault("--center", config.centerText);
            values.remove("--center");
            config.sealImage = values.remove("--seal-image");
            config.page = values.getOrDefault("--page", config.page);
            values.remove("--page");
            config.position = values.getOrDefault("--position", config.position);
            values.remove("--position");
            if (values.containsKey("--x")) config.x = Float.parseFloat(values.remove("--x"));
            if (values.containsKey("--y")) config.y = Float.parseFloat(values.remove("--y"));
            if (values.containsKey("--size")) config.size = Float.parseFloat(values.remove("--size"));
            if (values.containsKey("--opacity")) config.opacity = Double.parseDouble(values.remove("--opacity"));
            if (!values.isEmpty()) throw new IllegalArgumentException("未知选项：" + values.keySet().iterator().next());
            if (config.size < 36 || config.size > 600) throw new IllegalArgumentException("--size 必须在36到600之间");
            if (config.opacity <= 0 || config.opacity > 1) throw new IllegalArgumentException("--opacity 必须大于0且不超过1");
            return config;
        }
    }
}
