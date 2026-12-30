package app.startrail.catalog;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClassificationTest {
    @Test void fieldWinsWithoutLosingContradiction(){
        var f=Classification.derive(Classification.fields("|制片国家/地区 = 美国\r\n|语言= 法语"),List.of("法国","欧美"),List.of());
        assertEquals(Set.of("美国"),f.regions());
        assertEquals(Set.of("法国"),f.hints());
        assertTrue(f.conflict());
    }
    @Test void coproductionAndIndependentDimensions(){
        var f=Classification.derive(List.of("日本 / 韩国、美国"),List.of("日本","欧美","喜剧","漫画改"),List.of("子供向","短片"));
        assertEquals(Set.of("日本","韩国","欧美"),f.groups());
        assertFalse(f.conflict());
        assertEquals(List.of("喜剧"),f.genres());
        assertEquals(List.of("子供向"),f.audiences());
        assertEquals(List.of("短片"),f.forms());
        assertEquals(List.of("漫画改"),f.origins());
    }
    @Test void noGuessFromLanguageOrCommunity(){
        var f=Classification.derive(Classification.fields("|语言=日本\n|上映国家=美国"),List.of("漫画改"),List.of("国产"));
        assertEquals(Set.of("待确认"),f.groups());
        assertEquals(Set.of("中国"),f.hints());
        assertEquals(Set.of("美国"),Classification.derive(List.of(),List.of("美国","欧美"),List.of()).regions());
    }
}
