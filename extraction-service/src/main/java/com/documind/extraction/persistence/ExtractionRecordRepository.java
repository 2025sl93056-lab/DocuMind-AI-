package com.documind.extraction.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ExtractionRecordRepository extends JpaRepository<ExtractionRecord, Long> {
}
