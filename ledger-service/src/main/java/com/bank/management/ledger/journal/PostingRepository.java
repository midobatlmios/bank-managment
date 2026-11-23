package com.bank.management.ledger.journal;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PostingRepository extends JpaRepository<Posting, Long> {
    List<Posting> findAllByEntry_Id(Long entryId);
}
