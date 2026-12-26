create sequence visit_photo_id_seq;

-- 연쇄 삭제를 두지 않는다. 사진 행을 먼저 삭제하지 않은 기록 삭제는 오류가 된다
create table visit_photo (
    id bigint primary key,
    visit_log_id bigint not null references visit_log (id),
    storage_key text not null,
    constraint visit_photo_storage_key_key unique (storage_key)
);

create index visit_photo_visit_log_id_idx on visit_photo (visit_log_id);
