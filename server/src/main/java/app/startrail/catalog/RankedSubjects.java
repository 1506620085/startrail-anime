package app.startrail.catalog;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import java.util.ArrayList;

/** Keyset pagination uses exactly the same non-null sort keys as the displayed list. */
final class RankedSubjects extends QueryWrapper<Subject> {
    void rank(String keyword,boolean preferChinese,Long cursor){
        var order=new ArrayList<String>();
        if(keyword.matches("[0-9]{1,18}"))order.add("(bangumi_id = "+formatParam(null,Long.parseLong(keyword))+")");
        if(!keyword.isBlank()){
            // MyBatis binds the user's query even inside ORDER BY and the cursor subquery.
            String term=formatParam(null,keyword.replace(" ",""));
            order.add("""
                (CASE
                   WHEN replace(lower(normalize(name_cn,NFKC)),' ','')=%1$s THEN 6
                   WHEN replace(lower(normalize(original_name,NFKC)),' ','')=%1$s THEN 5
                   WHEN EXISTS (SELECT FROM subject_names n WHERE n.subject_id=subjects.id
                                AND replace(n.normalized,' ','')=%1$s) THEN 4
                   WHEN strpos(replace(lower(normalize(name_cn,NFKC)),' ',''),%1$s)=1 THEN 3
                   WHEN strpos(replace(lower(normalize(name_cn,NFKC)),' ',''),%1$s)>0 THEN 2
                   ELSE 1 END)
                """.formatted(term));
        }
        if(preferChinese)order.add("(name_cn <> '')");
        if(!keyword.isBlank()){
            order.add("coalesce((SELECT voters FROM subject_stats WHERE subject_id=subjects.id),0)");
            order.add("coalesce((SELECT score FROM subject_stats WHERE subject_id=subjects.id),0)");
            order.add("coalesce(premiere,date '0001-01-01')");
        }
        order.add("id");
        String tuple=String.join(",",order);
        if(cursor!=null)apply("("+tuple+") < (SELECT "+tuple+" FROM subjects WHERE id={0})",cursor);
        order.forEach(this::orderByDesc);
    }
}
