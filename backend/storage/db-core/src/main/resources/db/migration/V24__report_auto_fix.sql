-- 노래 신고 자동 검증 · 수정 이력.
-- 사후 롤백 원본, 24시간 쿨다운, 일일 호출 상한, 이전 video_link 재선택 방지에 함께 쓴다.
-- song_id 는 곡이 지워져도 이력이 남아야 하므로 FK 를 걸지 않는다.
create table report_auto_fix (
    id bigint not null auto_increment,
    report_id bigint not null,
    song_id bigint not null,
    fix_type varchar(20) not null,
    status varchar(20) not null,
    before_value text,
    after_value text,
    reason text,
    created_at datetime(6) not null,
    rolled_back_at datetime(6),
    primary key (id),
    constraint fk_report_auto_fix_report foreign key (report_id) references report (id) on delete cascade
) engine = InnoDB;

create index idx_report_auto_fix_report on report_auto_fix (report_id);
create index idx_report_auto_fix_song_type_created on report_auto_fix (song_id, fix_type, created_at);
create index idx_report_auto_fix_type_created on report_auto_fix (fix_type, created_at);
