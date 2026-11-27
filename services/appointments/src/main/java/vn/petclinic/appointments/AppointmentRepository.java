package vn.petclinic.appointments;

import jakarta.persistence.LockModeType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface AppointmentRepository extends JpaRepository<Appointment, Long> {
    @Query("""
            select a from Appointment a
            where (:petId is null or a.petId = :petId) and (:vetId is null or a.vetId = :vetId)
                and (a.startTime >= coalesce(:start, a.startTime))
                and (a.startTime < :end or :allDays = true)
                and (:status is null or a.status = :status)
            order by a.startTime, a.id
            """)
    List<Appointment> matching(Long petId, Long vetId, OffsetDateTime start, OffsetDateTime end,
                               boolean allDays, Appointment.Status status);

    @Query("""
            select a from Appointment a
            where a.status <> vn.petclinic.appointments.Appointment.Status.CANCELLED
                and (a.vetId = :vetId or a.petId = :petId)
                and a.startTime < :end and a.endTime > :start
            """)
    List<Appointment> overlapping(long vetId, Long petId, OffsetDateTime start, OffsetDateTime end);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Appointment a where a.id = :id")
    Optional<Appointment> lockById(long id);
}
