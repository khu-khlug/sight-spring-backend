package com.sight.service

import com.sight.config.QueryDslConfig
import com.sight.core.exception.BadRequestException
import com.sight.domain.file.FileUpload
import com.sight.domain.group.GroupCard
import com.sight.domain.group.testGroup
import com.sight.repository.FileUploadRepository
import com.sight.repository.GroupCardRepository
import com.sight.repository.GroupFileRepository
import com.sight.repository.GroupRepository
import jakarta.persistence.EntityManagerFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.orm.jpa.EntityManagerHolder
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.testcontainers.containers.MySQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Instant

@DataJpaTest(properties = ["spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never"])
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(QueryDslConfig::class)
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class GroupCardCoverPersistenceTest {
    @Autowired
    private lateinit var groups: GroupRepository

    @Autowired
    private lateinit var cards: GroupCardRepository

    @Autowired
    private lateinit var uploads: FileUploadRepository

    @Autowired
    private lateinit var groupFiles: GroupFileRepository

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @Autowired
    private lateinit var entityManagerFactory: EntityManagerFactory

    @Test
    fun `업로드 확인 중 카드가 삭제되면 커버를 지정하지 않고 삭제 상태를 유지한다`() {
        groups.save(testGroup(id = GROUP_ID, leaderMemberId = MEMBER_ID))
        cards.save(GroupCard(CARD_ID, GROUP_ID, 5L, MEMBER_ID, "카드", 1L, Instant.now()))
        uploads.save(
            FileUpload(
                id = UPLOAD_ID,
                fileKey = "cover-key",
                uploaderMemberId = MEMBER_ID,
                apiPath = GroupFilePaths.cardCoverUploadApiPath(GROUP_ID, CARD_ID),
                fileName = "cover.png",
                size = 1L,
                contentType = "image/png",
                createdAt = Instant.now(),
            ),
        )
        val storage =
            mock<StorageService> {
                on { isFileExists(any()) } doAnswer {
                    // 저장소를 확인하는 동안 다른 요청이 카드를 삭제한다.
                    jdbc.update(
                        "UPDATE khlug_group_card SET deleted_at = NOW(), list_id = NULL, position = NULL WHERE id = ?",
                        CARD_ID,
                    )
                    true
                }
            }
        val service =
            GroupCardCoverService(
                groups, cards, uploads, groupFiles, storage,
                mock(), mock(), mock(), mock(), mock(), mock(), transactionManager,
            )

        // 운영과 같이 요청 전체가 하나의 영속성 컨텍스트를 쓰게 한다(open-in-view).
        val entityManager = entityManagerFactory.createEntityManager()
        TransactionSynchronizationManager.bindResource(entityManagerFactory, EntityManagerHolder(entityManager))
        val exception =
            try {
                assertThrows<BadRequestException> { service.updateCardCover(GROUP_ID, CARD_ID, MEMBER_ID, UPLOAD_ID) }
            } finally {
                TransactionSynchronizationManager.unbindResource(entityManagerFactory)
                entityManager.close()
            }

        assertEquals("삭제된 카드입니다.", exception.message)
        val row = jdbc.queryForMap("SELECT deleted_at, list_id FROM khlug_group_card WHERE id = ?", CARD_ID)
        assertNotNull(row["deleted_at"])
        assertNull(row["list_id"])
    }

    companion object {
        private const val GROUP_ID = 1L
        private const val CARD_ID = 2L
        private const val MEMBER_ID = 10L
        private const val UPLOAD_ID = "01ARZ3NDEKTSV4RRFFQ69G5FAV"

        @Container
        @ServiceConnection
        @JvmStatic
        val mysql = MySQLContainer("mysql:8.0")
    }
}
