import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Random;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;

/**
 * 개선 후보(docs/improvement-candidates.md)의 P4에 쓸 가짜 사진을 만든다. 화면이 올리는 것과 같은 크기(2048x1536, JPEG 품질 0.85)이고, 내용은 색이 천천히 바뀌는 바탕에 잡음을 더한 것이다.
 * 사진 끝에는 긴 변 384픽셀로 줄인 축소본 JPEG(품질 0.85)를 이어 붙인다.
 *
 * <pre>
 * java scripts/perf/Photos.java --noise 24 [--count 10] [--height 1536] [--out build/perf/photos]
 * </pre>
 *
 * 잡음이 클수록 파일이 크다. 출력하는 크기를 보고 noise를 바꿔 보통 사진(약 700KB로 가정)을 맞춘다.
 * 큰 사진(약 2.9MB, specs/008-visit-photos/research.md의 R4에 있는 잡음 사진)은 정사각형이라 --height 2048을 함께 준다. 1536에서는 noise 255도 약 2.2MB다.
 * 만드는 것: --out 폴더의 01.jpg부터 count장. 지우는 것: 없음(같은 이름은 덮어쓴다).
 */
public class Photos {

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        int noise = -1;
        int count = 10;
        int height = 1536;
        Path out = Path.of("build/perf/photos");
        for (int i = 0; i + 1 < args.length; i += 2) {
            switch (args[i]) {
                case "--noise" -> noise = Integer.parseInt(args[i + 1]);
                case "--count" -> count = Integer.parseInt(args[i + 1]);
                case "--height" -> height = Integer.parseInt(args[i + 1]);
                case "--out" -> out = Path.of(args[i + 1]);
                default -> throw new IllegalArgumentException("모르는 선택: " + args[i]);
            }
        }
        if (noise < 0 || noise > 255 || count < 1) {
            throw new IllegalArgumentException("--noise는 0부터 255까지, --count는 1 이상입니다");
        }
        Files.createDirectories(out);
        for (int n = 1; n <= count; n++) {
            Path file = out.resolve("%02d.jpg".formatted(n));
            BufferedImage picture = picture(noise, n, height);
            byte[] photo = jpeg(picture);
            byte[] small = jpeg(thumbnail(picture));
            Files.write(file, photo);
            Files.write(file, small, StandardOpenOption.APPEND);
            System.out.println(file + " " + Files.size(file) / 1024 + "KB(축소본 " + small.length / 1024 + "KB)");
        }
    }

    private static BufferedImage picture(int noise, int seed, int height) {
        Random random = new Random(seed);
        BufferedImage image = new BufferedImage(2048, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int rgb = 0;
                for (int channel = 0; channel < 3; channel++) {
                    double wave = Math.sin(x / 180.0 + seed + channel) + Math.cos(y / 140.0 + channel);
                    int value = (int) (128 + 50 * wave) + random.nextInt(noise + 1) - noise / 2;
                    rgb = rgb << 8 | Math.clamp(value, 0, 255);
                }
                image.setRGB(x, y, rgb);
            }
        }
        return image;
    }

    private static BufferedImage thumbnail(BufferedImage picture) {
        double scale = 384.0 / Math.max(picture.getWidth(), picture.getHeight());
        int width = (int) Math.round(picture.getWidth() * scale);
        int height = (int) Math.round(picture.getHeight() * scale);
        BufferedImage small = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = small.createGraphics();
        // 그냥 줄여 그리면 점을 골라내기만 해 잡음이 남고 파일이 커진다
        graphics.drawImage(picture.getScaledInstance(width, height, Image.SCALE_AREA_AVERAGING), 0, 0, null);
        graphics.dispose();
        return small;
    }

    private static byte[] jpeg(BufferedImage image) throws Exception {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(0.85f);
        var bytes = new ByteArrayOutputStream();
        try (var output = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(output);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }
}
