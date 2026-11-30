package com.fungame.songquiz.domain.report;

import com.fungame.songquiz.storage.SongRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class ReportAutoFixReader {

    private final SongRepository songRepository;

    @Transactional(readOnly = true)
    public boolean isVideoLinkUsedByOtherSong(String videoLink, Long songId) {
        return songRepository.existsByVideoLinkAndIdNot(videoLink, songId);
    }
}
