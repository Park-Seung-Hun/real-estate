package estate.support;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;

/** 코드로 만드는 작은 테스트 사진(008 research R11). 이미지 파일을 저장소에 두지 않는다. */
public final class Jpegs {

    /** 메타데이터에 넣는 가짜 글자. 사진에 남았는지 이 글자로 찾는다. */
    public static final String MARKER = "FAKE-METADATA-DO-NOT-KEEP";

    private static final String METADATA_FORMAT = "javax_imageio_jpeg_image_1.0";

    private Jpegs() {
    }

    /** 기본형 색 사진. 이웃한 픽셀의 색이 서로 다르다. */
    public static byte[] baseline(int width, int height) {
        return write(image(width, height, BufferedImage.TYPE_INT_RGB), false, false);
    }

    /** 점진형 색 사진. 스캔이 여럿이다. */
    public static byte[] progressive(int width, int height) {
        return write(image(width, height, BufferedImage.TYPE_INT_RGB), true, false);
    }

    /** 색 성분이 하나인 기본형 사진. */
    public static byte[] gray(int width, int height) {
        return write(image(width, height, BufferedImage.TYPE_BYTE_GRAY), false, false);
    }

    /** 재시작 간격이 1인 기본형 색 사진. DRI 구간과 그림 자료 안의 RST가 있다. */
    public static byte[] withRestarts(int width, int height) {
        return write(image(width, height, BufferedImage.TYPE_INT_RGB), false, true);
    }

    /** 구간 하나: 0xFF, 종류, 길이(길이 두 바이트 포함), 내용. */
    public static byte[] segment(int marker, byte[] content) {
        int length = content.length + 2;
        return concat(new byte[] {(byte) 0xFF, (byte) marker, (byte) (length >> 8), (byte) length}, content);
    }

    /** 시작 표시 바로 뒤에 구간들을 차례로 넣는다. */
    public static byte[] insertAfterSoi(byte[] jpeg, byte[]... segments) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        for (byte[] segment : segments) {
            out.writeBytes(segment);
        }
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    /** MARKER가 든 EXIF와 설명(COM)을 넣는다. */
    public static byte[] withFakeMetadata(byte[] jpeg) {
        return insertAfterSoi(jpeg,
                segment(0xE1, ("Exif\0\0" + MARKER).getBytes(StandardCharsets.US_ASCII)),
                segment(0xFE, MARKER.getBytes(StandardCharsets.US_ASCII)));
    }

    /** 축소본까지 있는 업로드 본문: 사진 바이트 바로 뒤에 축소본 바이트. */
    public static byte[] withThumbnail(byte[] photo, byte[] thumbnail) {
        return concat(photo, thumbnail);
    }

    /** 푼 그림의 모든 픽셀(왼쪽 위부터 한 줄씩). */
    public static int[] pixels(byte[] jpeg) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(jpeg));
            return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 바이트 하나를 글자 하나로. 바이트열이 들어 있는지를 글자로 찾는다. */
    public static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static BufferedImage image(int width, int height, int type) {
        BufferedImage image = new BufferedImage(width, height, type);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int red = (x * 37 + y * 91) & 0xFF;
                int green = (x * 59 + y * 23) & 0xFF;
                int blue = (x * 17 + y * 71) & 0xFF;
                image.setRGB(x, y, red << 16 | green << 8 | blue);
            }
        }
        return image;
    }

    private static byte[] write(BufferedImage image, boolean progressive, boolean restarts) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            if (progressive) {
                param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
            }
            IIOMetadata metadata = writer.getDefaultImageMetadata(new ImageTypeSpecifier(image), param);
            if (restarts) {
                addRestartInterval(metadata);
            }
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, metadata), param);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    private static void addRestartInterval(IIOMetadata metadata) throws IOException {
        IIOMetadataNode dri = new IIOMetadataNode("dri");
        dri.setAttribute("interval", "1");
        IIOMetadataNode markerSequence = new IIOMetadataNode("markerSequence");
        markerSequence.appendChild(dri);
        IIOMetadataNode root = new IIOMetadataNode(METADATA_FORMAT);
        root.appendChild(new IIOMetadataNode("JPEGvariety"));
        root.appendChild(markerSequence);
        metadata.mergeTree(METADATA_FORMAT, root);
    }

    private static byte[] concat(byte[] first, byte[] second) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(first);
        out.writeBytes(second);
        return out.toByteArray();
    }
}
