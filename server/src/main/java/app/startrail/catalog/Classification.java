package app.startrail.catalog;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/** Exact field and tag matching only. Title, setting, language and outsourcing do not establish origin. */
public final class Classification {
    private Classification(){}
    static final tools.jackson.databind.ObjectMapper JSON=new tools.jackson.databind.ObjectMapper();
    static final String PLATFORM_SQL="CASE WHEN platform IN ('TV','剧场版','OVA','WEB','动态漫画') THEN platform ELSE '其他' END";
    static void check(String value,List<String> options){
        if(value.length()>100||!options.containsAll(Arrays.asList(value.split(",",-1))))throw CatalogProblem.bad();
    }
    public static final List<String> GROUPS=List.of("日本","中国","港澳台","韩国","欧美","其他地区","待确认");
    public static final List<String> PLATFORMS=List.of("TV","剧场版","OVA","WEB","动态漫画","其他");
    public static final List<String> AIRING=List.of("未开播","预计连载中","预计完结","待确认");
    public static final List<String> GENRES=List.of("奇幻","战斗","科幻","恋爱","日常","喜剧","校园","冒险","百合","后宫","机战",
        "玄幻","悬疑","运动","穿越","音乐","剧情","历史","推理","萌系","武侠","美食","职场","恐怖","惊悚","偶像","热血","异世界");
    public static final List<String> AUDIENCES=List.of("子供向","少年向","少女向","青年向","女性向");
    public static final List<String> ORIGINS=List.of("原创","漫画改","小说改","游戏改","影视改","动画改","同人");
    public static final List<String> FORMS=List.of("短片","短片集","MV","PV","CM","动态漫画");
    private static final Set<String> WEST=Set.of(("欧美 美国 加拿大 英国 法国 德国 意大利 西班牙 葡萄牙 比利时 荷兰 瑞典 波兰 "+
        "捷克 捷克斯洛伐克 斯洛伐克 瑞士 芬兰 丹麦 奥地利 爱尔兰 挪威 匈牙利 罗马尼亚 南斯拉夫 西德 东德 爱沙尼亚 乌克兰 俄罗斯 苏联 欧洲").split(" "));
    private static final Set<String> OTHER=Set.of(("马来西亚 印度 泰国 澳大利亚 新西兰 巴西 阿根廷 墨西哥 智利 南非 以色列 伊朗 新加坡 "+
        "菲律宾 印度尼西亚 越南 土耳其 巴基斯坦 古巴 秘鲁 哥伦比亚 埃及").split(" "));
    private static final Map<String,String> ALIASES=Map.ofEntries(
        Map.entry("中国香港","香港"),Map.entry("中国台湾","台湾"),Map.entry("中国澳门","澳门"),
        Map.entry("大陆","中国大陆"),Map.entry("中国内地","中国大陆"),Map.entry("日本国","日本"),
        Map.entry("中华人民共和国","中国"),Map.entry("USA","美国"),Map.entry("United States of America","美国"),
        Map.entry("日本动画","日本"),Map.entry("国产","中国"),Map.entry("国创","中国"));
    private static final Pattern FIELD=Pattern.compile("(?m)^\\s*\\|[ \\t]*([^=\\r\\n]{1,18})=([^\\r\\n]*)");
    public static boolean regionKey(String key){
        return Set.of("制片国家/地区","国家","地区","国家/地区","制作地区","制作国家","制片国家","地区/国家",
            "制作国家/地区","制片地区","产地","国家地区","制片地区/国家").contains(clean(key).replaceAll("[\\s:]",""));
    }
    private static String clean(String s){return Normalizer.normalize(s.strip(),Normalizer.Form.NFKC);}
    private static String group(String place){
        return switch(place){
            case "中国","中国大陆" -> "中国";
            case "香港","澳门","台湾" -> "港澳台";
            case "日本","韩国" -> place;
            default -> WEST.contains(place)?"欧美":OTHER.contains(place)?"其他地区":null;
        };
    }
    private static void add(Set<String> out,String value){
        String name=clean(value);
        name=ALIASES.getOrDefault(name,name);
        if(group(name)!=null)out.add(name);
    }
    private static void simplify(Set<String> places){
        if(places.contains("中国大陆"))places.remove("中国");
        if(places.stream().anyMatch(x->WEST.contains(x)&&!x.equals("欧美")&&!x.equals("欧洲")))places.remove("欧美");
    }
    public static List<String> fields(String box){
        var values=new ArrayList<String>();
        var match=FIELD.matcher(box);
        while(match.find())if(regionKey(match.group(1)))values.add(match.group(2));
        return values;
    }
    public record Facets(Set<String> regions,Set<String> groups,String source,Set<String> hints,boolean conflict,
                         List<String> genres,List<String> audiences,List<String> origins,List<String> forms){}
    public static Facets derive(Collection<String> fields,Collection<String> meta,Collection<String> tags){
        var explicit=new TreeSet<String>();
        for(String field:fields)for(String part:clean(field).split("[/、,;|&]+"))add(explicit,part);
        var marked=new TreeSet<String>();
        meta.forEach(t->add(marked,t));
        simplify(explicit);simplify(marked);
        var chosen=explicit.isEmpty()?marked:explicit;
        var hints=new TreeSet<String>();
        if(chosen.isEmpty())tags.forEach(t->add(hints,t));
        boolean conflict=false;
        if(!explicit.isEmpty())for(String place:marked){
            if(explicit.contains(place))continue;
            if(place.equals("欧美")&&explicit.stream().anyMatch(WEST::contains))continue;
            if(place.equals("中国")&&explicit.contains("中国大陆"))continue;
            if(place.equals("中国大陆")&&explicit.contains("中国"))continue;
            if(WEST.contains(place)&&explicit.contains("欧美"))continue;
            hints.add(place);
            conflict=true;
        }
        simplify(hints);
        var groups=new TreeSet<String>();
        for(String name:chosen)groups.add(group(name));
        if(chosen.isEmpty())groups.add("待确认");
        var labels=new HashSet<>(meta);
        labels.addAll(tags);
        return new Facets(chosen.isEmpty()?Set.of("待确认"):chosen,groups,
            !explicit.isEmpty()?"资料栏":marked.isEmpty()?"待确认":"元标签",hints,conflict,
            GENRES.stream().filter(labels::contains).toList(),AUDIENCES.stream().filter(labels::contains).toList(),
            ORIGINS.stream().filter(labels::contains).toList(),FORMS.stream().filter(labels::contains).toList());
    }
}
