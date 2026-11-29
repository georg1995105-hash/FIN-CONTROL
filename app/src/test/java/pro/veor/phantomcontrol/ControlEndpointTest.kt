package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test

class ControlEndpointTest {
    @Test fun originAndFixedRoute(){
        assertEquals("https://example.test",ControlEndpoint.normalize(" https://example.test/ "))
        assertEquals("https://example.test:8443/v1/tasks",ControlEndpoint.url("https://example.test:8443","/v1/tasks").toString())
    }
    @Test fun rejectsUnsafeOrigins(){
        listOf("http://example.test","https://u:p@example.test","https://example.test/path","https://example.test/?q=1","https://example.test/#x","file:///tmp/x","https://example.test:99999").forEach {
            assertTrue(it,runCatching{ControlEndpoint.normalize(it)}.isFailure)
        }
    }
    @Test fun enrollmentRoutes(){
        assertEquals("https://example.test/v1/session",ControlEndpoint.url("https://example.test","/v1/session").toString())
        assertEquals("https://example.test/v1/session/revoke",ControlEndpoint.url("https://example.test","/v1/session/revoke").toString())
    }
    @Test fun preservesDedicatedPrefixOnRequests(){
        val endpoint = "https://example.test/phantom-control/"
        assertEquals("https://example.test/phantom-control", ControlEndpoint.normalize(endpoint))
        assertEquals("https://example.test/phantom-control/v1/session",
            ControlEndpoint.url(endpoint, "/v1/session").toString())
    }
    @Test fun refusesAmbiguousPrefixes(){
        listOf("/%70hantom-control", "/phantom-control//", "/phantom-control/..",
            "//phantom-control", "/phantom-control/api").forEach { path ->
            assertTrue(path, runCatching { ControlEndpoint.normalize("https://example.test$path") }.isFailure)
        }
    }
    @Test fun queuedCancellationRoute(){
        assertEquals("https://example.test/v1/tasks/cancel",ControlEndpoint.url("https://example.test","/v1/tasks/cancel").toString())
    }
    @Test fun quickActionRoutesAreExactAndPreserveDedicatedPrefix(){
        val origin="https://example.test/phantom-control/"
        val allowed=listOf("/v1/actions", "/v1/actions/save", "/v1/actions/delete",
            "/v1/actions/run", "/v1/actions/history", "/v1/actions/layout", "/v1/actions/result")
        allowed.forEach{ path ->
            assertEquals("https://example.test/phantom-control"+path,
                ControlEndpoint.url(origin,path).toString())
        }
        listOf("/v1/actions/shell", "/v1/actions/../tasks", "/v1/actions/execute",
            "/v1/actions//run", "/v1/actions?method=run").forEach{path ->
            assertTrue(path,runCatching{ControlEndpoint.url(origin,path)}.isFailure)
        }
    }
    @Test fun developmentRoutesAreExactAndPreserveDedicatedPrefix(){
        val origins = listOf("https://example.test", "https://example.test/phantom-control/")
        val allowed = listOf("/v1/projects/development", "/v1/projects/development/jobs")
        val denied = listOf("/v1/projects/development/shell", "/v1/projects/development/jobs/extra",
            "/v1/projects/development/../tasks", "/v1/projects/development//jobs",
            "/v1/projects/development?x=1", "/v1/projects/development%2Fjobs", "//evil.test/x")
        origins.forEach { origin ->
            allowed.forEach { path ->
                assertEquals(origin.trimEnd('/') + path, ControlEndpoint.url(origin, path).toString())
            }
            denied.forEach { path ->
                assertTrue(path, runCatching { ControlEndpoint.url(origin, path) }.isFailure)
            }
        }
    }
    @Test fun autopilotRoutesNeverAcceptCommandsOrOtherTargets(){
        listOf("/v1/autopilot","/v1/autopilot/switch","/v1/autopilot/events").forEach{ path ->
            assertEquals("https://example.test/phantom-control"+path,ControlEndpoint.url("https://example.test/phantom-control",path).toString())
        }
        listOf("/v1/autopilot/shell","/v1/autopilot/restart","/v1/autopilot/switch?enabled=true").forEach{ path ->
            assertTrue(runCatching{ControlEndpoint.url("https://example.test",path)}.isFailure)
        }
    }
    @Test fun refusesArbitraryRoute(){
        assertTrue(runCatching{ControlEndpoint.url("https://example.test","//evil.test/x")}.isFailure)
    }
}
