package com.fanevent.consumer.service;

import com.fanevent.consumer.repository.WinnerStreamRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/** Redis Stream에서 신규 당첨 메시지를 묶음으로 읽어 처리 서비스에 전달한다. */
@Service
@Profile("!event-open")
@RequiredArgsConstructor
public class StreamReaderService {
    private final WinnerStreamRepository stream;
    private final MessageProcessorService processor;

    public int readAndProcess() {
        var messages = stream.read();
        processor.process(messages);
        return messages.size();
    }
}
