package pt.lffleal.garagemlivre

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Só corre uma sincronização de cada vez. */
class SyncTest {
    @Test fun segundaSincronizacaoAoMesmoTempoEsperaAVez() {
        val inside = CountDownLatch(1)
        val release = CountDownLatch(1)
        val t = Thread { Sync.exclusive { inside.countDown(); release.await(5, TimeUnit.SECONDS); "primeira" } }
        t.start()
        assertEquals(true, inside.await(5, TimeUnit.SECONDS))
        // Enquanto a primeira corre, outra recebe a mensagem em vez de correr ao mesmo tempo.
        assertEquals(Sync.BUSY, Sync.exclusive { "segunda" })
        release.countDown(); t.join(5000)
        // Acabada a primeira, já se pode sincronizar.
        assertEquals("terceira", Sync.exclusive { "terceira" })
    }

    @Test fun aMesmaSincronizacaoPodeChamarOHistorico() {
        // run() chama importHistory() na primeira vez: dentro da mesma sincronização não pode bloquear.
        assertEquals("dentro", Sync.exclusive { Sync.exclusive { "dentro" } })
    }
}
