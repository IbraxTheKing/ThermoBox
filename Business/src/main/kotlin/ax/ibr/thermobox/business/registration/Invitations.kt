package ax.ibr.thermobox.business.registration

import com.fasterxml.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64

/** An invitation as an ADMIN sees it: its code is only known when it is made. */
data class Invitation(val id: String, val note: String?, val createdBy: String?, val createdAt: String, val expiresAt: String)

/**
 * Invitations to create an account, each good for one account, until it expires.
 *
 * In `invitations/` of the data folder, one file each: no table, so that 27.1.1 leaves the
 * database as 27.1.0 made it. The file is named after the SHA-256 of the code, and the code is
 * not kept: whoever reads the folder cannot use it. Using an invitation is deleting its file,
 * which only one request can do, among several servers sharing the folder too.
 */
class Invitations(private val folder: Path, private val now: () -> Instant = Instant::now) {

    private val json = ObjectMapper()

    /** The invitation, and its code: the only time it is given. */
    fun create(validity: Duration, note: String?, by: String?): Pair<Invitation, String> {
        require(validity >= Duration.ofHours(1) && validity <= Duration.ofDays(90)) { "An invitation is valid from 1 hour to 90 days" }
        require((note?.length ?: 0) <= 200) { "The note is too long (200 characters at most)" }
        check(list().size < MAX) { "Too many invitations: remove some first" }
        val code = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24).also { RANDOM.nextBytes(it) })
        val at = now()
        val invitation = Invitation(hash(code), note?.trim()?.ifEmpty { null }, by, at.toString(), at.plus(validity).toString())
        write(invitation)
        return invitation to code
    }

    /** Those that can still be used, the latest first; the expired ones are deleted on the way. */
    fun list(): List<Invitation> {
        if (!Files.isDirectory(folder)) return emptyList()
        return Files.newDirectoryStream(folder, "*.json").use { it.toList() }
            .mapNotNull { f ->
                val invitation = read(f) ?: return@mapNotNull null
                if (expired(invitation)) null.also { runCatching { Files.deleteIfExists(f) } } else invitation
            }
            .sortedByDescending { it.createdAt }
    }

    fun remove(id: String): Boolean = ID.matches(id) && Files.deleteIfExists(file(id))

    /** Takes the invitation of [code]: nobody else can use it from then on. Null when it is not valid. */
    fun take(code: String?): Invitation? {
        val c = code?.trim()?.takeIf { it.length in 1..200 } ?: return null
        val f = file(hash(c))
        val invitation = read(f) ?: return null
        try {
            Files.delete(f)
        } catch (e: NoSuchFileException) {
            return null // taken meanwhile
        }
        return invitation.takeUnless { expired(it) }
    }

    /** The account was not created (name already taken…): the invitation can be used again. */
    fun giveBack(invitation: Invitation) = write(invitation)

    private fun expired(i: Invitation) = !Instant.parse(i.expiresAt).isAfter(now())

    private fun file(id: String) = folder.resolve("$id.json")

    private fun read(f: Path): Invitation? = runCatching {
        val n = json.readTree(Files.readAllBytes(f))
        fun text(k: String) = n[k]?.takeIf { it.isTextual }?.asText()
        Invitation(f.fileName.toString().removeSuffix(".json"), text("note"), text("createdBy"), text("createdAt")!!, text("expiresAt")!!.also { Instant.parse(it) })
    }.getOrNull()

    private fun write(i: Invitation) {
        Files.createDirectories(folder)
        val tmp = folder.resolve("${i.id}.tmp")
        Files.write(tmp, json.writeValueAsBytes(mapOf("note" to i.note, "createdBy" to i.createdBy, "createdAt" to i.createdAt, "expiresAt" to i.expiresAt)))
        runCatching { Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------")) }
        Files.move(tmp, file(i.id), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    companion object {
        private const val MAX = 1_000
        private val RANDOM = SecureRandom()
        private val ID = Regex("^[0-9a-f]{64}$")

        private fun hash(code: String) = MessageDigest.getInstance("SHA-256").digest(code.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
