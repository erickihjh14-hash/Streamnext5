package com.streamnext.app.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Aislamiento por perfil (plan de pulido final): los buckets `profile_*`
 * son locales (Room/LocalStore) igual que invitado/`local_*`; un uid de
 * Firebase nunca lo es. Sin esto, historial y marcadores de un perfil
 * local caían en la ruta de Firestore y se perdían mezclados.
 */
class LocalProfileBucketTest {

    @Test
    fun `profile buckets are local-only buckets`() {
        assertTrue(CineHubRepository.isLocalOnlyUserId("profile_m1abc"))
        assertTrue(CineHubRepository.isLocalOnlyUserId("guest_user"))
        assertTrue(CineHubRepository.isLocalOnlyUserId("local_invitado"))
        assertTrue(CineHubRepository.isLocalOnlyUserId("local_google123"))
    }

    @Test
    fun `cloud uids are not local buckets`() {
        assertFalse(CineHubRepository.isLocalOnlyUserId("AbC123FirebaseUid"))
        assertFalse(CineHubRepository.isLocalOnlyUserId(""))
    }
}
