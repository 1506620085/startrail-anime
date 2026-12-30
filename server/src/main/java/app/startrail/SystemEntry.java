package app.startrail;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("system_entries")
public class SystemEntry {
    @TableId
    public String code;
    public String label;
}
