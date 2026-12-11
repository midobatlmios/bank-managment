package com.bank.management.auth.user;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {
    boolean existsByEmail(String email);

    Optional<User> findByEmail(String email);

    boolean existsByRole(Role role);

    /** The oldest user with this role: for the demo seeder, the admin who "verified" the demo customers. */
    Optional<User> findFirstByRoleOrderByIdAsc(Role role);

    boolean existsByPhone(String phone);

    /** Is this phone number used by <i>another</i> user? (Keeping your own number isn't a duplicate.) */
    boolean existsByPhoneAndIdNot(String phone, long id);

    boolean existsByNationalIdHmac(byte[] nationalIdHmac);

    /**
     * {@code SELECT ... FOR UPDATE}: login reads the failure counter, adds one and writes it back.
     * Without the lock, two wrong passwords at the same moment could both read 4 and both write 5,
     * losing one failure; an attacker sending many guesses in parallel would get past the limit.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.email = :email")
    Optional<User> findByEmailForUpdate(@Param("email") String email);

    /** Same reason as above, for change-password: a wrong current password is counted like a failed login. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") long id);
}
