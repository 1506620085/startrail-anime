package app.startrail.catalog;

import java.net.SocketTimeoutException;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.*;
import org.springframework.web.client.RestClient;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class BangumiClientTest {
    @Test void proxyIsOptionalAndScoped(){
        assertSame(java.net.Proxy.NO_PROXY,BangumiBudget.parseProxy(""));
        assertEquals(java.net.Proxy.Type.HTTP,BangumiBudget.parseProxy("http://127.0.0.1:3128").type());
        for(String invalid:new String[]{"socks://localhost:1080","http://localhost","http://localhost:0",
                "http://user:pass@localhost:3128","http://localhost:3128/path"})
            assertThrows(IllegalArgumentException.class,()->BangumiBudget.parseProxy(invalid));
    }
    private final RestClient.Builder builder=RestClient.builder().baseUrl("https://api.bgm.tv/v0");
    private final MockRestServiceServer server=MockRestServiceServer.bindTo(builder).build();
    private final BangumiClient api=new BangumiClient(new BangumiBudget("test",null){
        @Override public <T>T call(String kind,Supplier<T> work){return work.get();}
    });
    BangumiClientTest(){ReflectionTestUtils.setField(api,"api",builder.build());}

    @Test void chineseSearchUsesFixedLengthUtf8AndAnimationFilter(){
        server.expect(requestTo("https://api.bgm.tv/v0/search/subjects?limit=20&offset=0"))
            .andExpect(request->assertTrue(request.getHeaders().getContentLength()>0))
            .andExpect(content().json("""
                {"keyword":"咒术回战","filter":{"type":[2],"nsfw":false}}
                """))
            .andRespond(withSuccess("""
                {"total":1,"data":[{"id":294993,"type":2,"nsfw":false,"name_cn":"咒术回战"}]}
                """,MediaType.APPLICATION_JSON));
        assertEquals("咒术回战",api.search("咒术回战",0).data().getFirst().name_cn());
        server.verify();
    }

    @Test void timeoutRetriesAreBounded(){
        server.expect(ExpectedCount.times(3),requestTo("https://api.bgm.tv/v0/subjects/1"))
            .andRespond(withException(new SocketTimeoutException()));
        assertEquals(503,assertThrows(CatalogProblem.class,()->api.snapshot(1)).status);
        server.verify();
    }

    @Test void rejectRepeatedIdsMissingPageAndOffsetDrift(){
        String row="{\"id\":2,\"sort\":1,\"type\":0,\"subject_id\":1}";
        for(String page:new String[]{"{\"total\":2,\"data\":["+row+","+row+"]}",
                "{\"total\":2,\"data\":[]}","{\"total\":1,\"offset\":4,\"data\":["+row+"]}"}){
            server.reset();
            server.expect(anything()).andRespond(withSuccess("{\"id\":1,\"type\":2,\"nsfw\":false}",MediaType.APPLICATION_JSON));
            server.expect(anything()).andRespond(withSuccess(page,MediaType.APPLICATION_JSON));
            assertEquals(503,assertThrows(CatalogProblem.class,()->api.snapshot(1)).status);
            server.verify();
        }
    }
}
