package app.startrail.catalog;

import com.baomidou.mybatisplus.annotation.*;
import java.time.*;

@TableName("subjects")
public class Subject {
    @TableId(type=IdType.AUTO) public Long id;
    public long bangumiId;
    public String nameCn;
    public String originalName;
    public String summary;
    public String platform;
    public String facets;
    public LocalDate premiere;
    public Integer planned;
    public boolean visible;
    public OffsetDateTime syncedAt;
    @TableField(exist=false) public Double score;
    @TableField(exist=false) public String relation;
}
