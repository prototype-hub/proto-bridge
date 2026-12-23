package com.gaiys.proto.prototypehub.web.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 没有唯一资产 ID 的集合入口，数据查询必须在分页和聚合前按当前动作注入类型范围。 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface ContentCollection {}
