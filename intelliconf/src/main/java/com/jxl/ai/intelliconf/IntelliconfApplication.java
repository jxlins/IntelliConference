package com.jxl.ai.intelliconf;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
@MapperScan(basePackageClasses = IntelliconfApplication.class, markerInterface = BaseMapper.class)
public class IntelliconfApplication {

    public static void main(String[] args) {
        SpringApplication.run(IntelliconfApplication.class, args);
    }

}
