package com.maisonrguig.app.orders

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ClientDao {
    @Insert suspend fun insert(client: Client): Long

    @Insert suspend fun insertAll(clients: List<Client>)

    @Update suspend fun update(client: Client): Int

    @Query("DELETE FROM clients WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("DELETE FROM clients")
    suspend fun deleteAll()

    @Query("SELECT * FROM clients WHERE id = :id")
    suspend fun byId(id: Long): Client?

    @Query("SELECT * FROM clients WHERE telephoneNormalise = :phone ORDER BY recherche, id")
    suspend fun byPhone(phone: String): List<Client>

    @Query("SELECT * FROM clients ORDER BY id")
    suspend fun all(): List<Client>

    @Query("SELECT * FROM clients WHERE id = :id")
    fun observe(id: Long): Flow<Client?>

    /** Exact matches first, then numbers that contain what was typed. */
    @Query(
        """SELECT * FROM clients WHERE telephoneNormalise LIKE '%' || :phone || '%'
           ORDER BY telephoneNormalise = :phone DESC, recherche, id LIMIT :limit""",
    )
    fun suggest(phone: String, limit: Int): Flow<List<Client>>

    @Query(
        """SELECT c.*, (SELECT COUNT(*) FROM commandes o WHERE o.clientId = c.id) AS nombreCommandes
           FROM clients c
           WHERE :text = '' OR c.recherche LIKE '%' || :text || '%' ESCAPE '\'
              OR (:phone <> '' AND c.telephoneNormalise LIKE '%' || :phone || '%')
           ORDER BY c.recherche, c.id LIMIT :limit""",
    )
    fun search(text: String, phone: String, limit: Int): Flow<List<ClientWithCount>>
}

@Dao
interface CafeDao {
    @Insert suspend fun insert(cafe: Cafe): Long

    @Insert suspend fun insertAll(cafes: List<Cafe>)

    @Update suspend fun update(cafe: Cafe): Int

    @Query("DELETE FROM cafes")
    suspend fun deleteAll()

    @Query("SELECT * FROM cafes WHERE id = :id")
    suspend fun byId(id: Long): Cafe?

    @Query("SELECT * FROM cafes ORDER BY id")
    suspend fun all(): List<Cafe>

    @Query("SELECT * FROM cafes WHERE id = :id")
    fun observe(id: Long): Flow<Cafe?>

    @Query("SELECT * FROM cafes WHERE actif = 1 ORDER BY recherche, id")
    fun observeActive(): Flow<List<Cafe>>

    @Query(
        """SELECT * FROM cafes
           WHERE :text = '' OR recherche LIKE '%' || :text || '%' ESCAPE '\'
              OR (:phone <> '' AND telephoneNormalise LIKE '%' || :phone || '%')
           ORDER BY actif DESC, recherche, id""",
    )
    fun search(text: String, phone: String): Flow<List<Cafe>>
}

@Dao
interface OrderDao {
    @Insert suspend fun insert(order: Order): Long

    @Insert suspend fun insertAll(orders: List<Order>)

    @Update suspend fun update(order: Order): Int

    @Query("DELETE FROM commandes WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("DELETE FROM commandes")
    suspend fun deleteAll()

    @Query("SELECT * FROM commandes WHERE id = :id")
    suspend fun byId(id: Long): Order?

    @Query("SELECT * FROM commandes WHERE cleHabituelle = :key")
    suspend fun byUsualKey(key: String): Order?

    @Query("SELECT * FROM commandes WHERE soumissionId = :submissionId")
    suspend fun bySubmission(submissionId: String): Order?

    @Query("SELECT * FROM commandes ORDER BY id")
    suspend fun all(): List<Order>

    @Query("SELECT COUNT(*) FROM commandes")
    suspend fun count(): Int

    @Query("SELECT * FROM commandes WHERE dateRecuperation = :date ORDER BY id DESC")
    suspend fun onDay(date: String): List<Order>

    @Query("SELECT * FROM commandes WHERE clientId = :clientId ORDER BY createdAt DESC, id DESC")
    suspend fun ofClient(clientId: Long): List<Order>

    @Query(
        """SELECT * FROM commandes WHERE cafeId = :cafeId AND dateRecuperation BETWEEN :start AND :end
           ORDER BY dateRecuperation, createdAt, id""",
    )
    suspend fun ofCafe(cafeId: Long, start: String, end: String): List<Order>

    @Query("SELECT * FROM commandes WHERE id = :id")
    fun observe(id: Long): Flow<Order?>

    @Query("SELECT * FROM commandes WHERE id IN (:ids) ORDER BY id")
    fun observeAll(ids: List<Long>): Flow<List<Order>>

    @Query("SELECT * FROM commandes WHERE dateRecuperation = :date ORDER BY id DESC")
    fun observeDay(date: String): Flow<List<Order>>

    @Query(
        """SELECT * FROM commandes WHERE statut = 'EN_ATTENTE' AND dateRecuperation < :today
           ORDER BY dateRecuperation DESC, id DESC LIMIT :limit""",
    )
    fun observeOverdue(today: String, limit: Int): Flow<List<Order>>

    @Query("SELECT COUNT(*) FROM commandes WHERE statut = 'EN_ATTENTE' AND dateRecuperation < :today")
    fun countOverdue(today: String): Flow<Int>

    @Query("SELECT * FROM commandes WHERE clientId = :clientId ORDER BY createdAt DESC, id DESC")
    fun observeClient(clientId: Long): Flow<List<Order>>

    @Query(
        """SELECT * FROM commandes WHERE cafeId = :cafeId AND dateRecuperation BETWEEN :start AND :end
           ORDER BY dateRecuperation, createdAt, id""",
    )
    fun observeCafe(cafeId: Long, start: String, end: String): Flow<List<Order>>

    @Query(
        """SELECT * FROM commandes
           WHERE type = 'PARTICULIER' AND (:text = '' OR recherche LIKE '%' || :text || '%' ESCAPE '\'
              OR (:phone <> '' AND telephoneNormalise LIKE '%' || :phone || '%') OR id = :number)
           ORDER BY dateRecuperation DESC, id DESC LIMIT :limit""",
    )
    fun searchIndividuals(text: String, phone: String, number: Long, limit: Int): Flow<List<Order>>
}

@Dao
interface MetaDao {
    @Query("SELECT valeur FROM meta WHERE cle = :key")
    suspend fun value(key: String): Long?

    @Query("SELECT valeur FROM meta WHERE cle = :key")
    fun observe(key: String): Flow<Long?>

    @Query("INSERT OR REPLACE INTO meta(cle, valeur) VALUES(:key, :value)")
    suspend fun set(key: String, value: Long)
}

@Database(
    entities = [Client::class, Cafe::class, Order::class, Meta::class],
    version = 1,
    exportSchema = true,
)
abstract class MaisonDatabase : RoomDatabase() {
    abstract fun clients(): ClientDao

    abstract fun cafes(): CafeDao

    abstract fun orders(): OrderDao

    abstract fun meta(): MetaDao

    companion object {
        const val FILE_NAME = "maison-rguig-commandes.db"

        /** No destructive fallback: a missing migration must fail loudly, never erase the only copy. */
        fun open(context: Context, name: String = FILE_NAME): MaisonDatabase =
            Room.databaseBuilder(context.applicationContext, MaisonDatabase::class.java, name).build()
    }
}
