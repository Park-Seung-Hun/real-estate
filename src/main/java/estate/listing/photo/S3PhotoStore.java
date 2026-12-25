package estate.listing.photo;

import estate.common.storage.S3Clients;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectsResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectIdentifier;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** 사진 파일을 S3 호환 저장소의 사진 버킷에 저장한다. */
public class S3PhotoStore implements PhotoStore, AutoCloseable {

    /** S3의 묶음 삭제 한 요청이 받는 키의 수. */
    private static final int DELETE_BATCH = 1000;

    private final S3Client client;
    private final String bucket;

    public S3PhotoStore(PhotoProperties properties) {
        this.client = S3Clients.create(properties.endpoint(), properties.region(), properties.accessKey(),
                properties.secretKey(), properties.timeout());
        this.bucket = properties.bucket();
    }

    @Override
    public void save(String key, byte[] content) {
        call("저장", () -> client.putObject(request -> request.bucket(bucket).key(key), RequestBody.fromBytes(content)));
    }

    @Override
    public Optional<byte[]> read(String key) {
        return call("읽기", () -> {
            try {
                return Optional.of(client.getObjectAsBytes(request -> request.bucket(bucket).key(key)).asByteArray());
            } catch (NoSuchKeyException e) {
                return Optional.empty();
            }
        });
    }

    @Override
    public void deleteAll(Collection<String> keys) {
        List<ObjectIdentifier> objects = keys.stream().map(key -> ObjectIdentifier.builder().key(key).build()).toList();
        for (int from = 0; from < objects.size(); from += DELETE_BATCH) {
            List<ObjectIdentifier> batch = objects.subList(from, Math.min(from + DELETE_BATCH, objects.size()));
            DeleteObjectsResponse response = call("삭제", () -> client.deleteObjects(
                    request -> request.bucket(bucket).delete(delete -> delete.objects(batch).quiet(true))));
            if (!response.errors().isEmpty()) {
                throw new StoreException("사진 파일 삭제에 실패했습니다: 삭제하지 못한 파일이 있음");
            }
        }
    }

    @Override
    public void list(Consumer<List<Item>> page) {
        String token = null;
        do {
            String current = token;
            ListObjectsV2Response response = call("목록 조회",
                    () -> client.listObjectsV2(request -> request.bucket(bucket).continuationToken(current)));
            page.accept(response.contents().stream()
                    .map(object -> new Item(object.key(), object.lastModified())).toList());
            token = response.nextContinuationToken();
        } while (token != null);
    }

    @Override
    public void close() {
        client.close();
    }

    private static <T> T call(String action, Supplier<T> request) {
        try {
            return request.get();
        } catch (SdkException e) {
            // 오브젝트 키, 버킷 이름, 주소가 메시지에 실리지 않게 원인 예외를 넘기지 않고 종류만 남긴다
            String status = e instanceof S3Exception s3 ? ", HTTP " + s3.statusCode() : "";
            throw new StoreException("사진 파일 " + action + "에 실패했습니다: " + e.getClass().getSimpleName() + status);
        }
    }
}
