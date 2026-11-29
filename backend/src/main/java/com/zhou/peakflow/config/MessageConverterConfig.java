package com.zhou.peakflow.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.xml.MappingJackson2XmlHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

@Slf4j
@Configuration
public class MessageConverterConfig implements WebMvcConfigurer {
    @Override
    public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
        boolean removed = converters.removeIf(c -> c instanceof MappingJackson2XmlHttpMessageConverter);
        if (removed) {
            log.info("【MVC 配置】已移除 XML 消息转换器（由 jackson-dataformat-xml 传递依赖引入），"
                    + "本服务对外恒定序列化为 JSON，避免同接口出现两种响应格式");
        }
    }
}
