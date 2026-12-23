---
id: tts_storyboard
name: 听书分镜
description: 完整正文统一分镜协议，按引擎能力动态启用演绎字段
version: 9
---

# 听书分镜

所有引擎及语种只使用 `modes/unified.md`，完整原文按自然段 P、候选 D 编号。统一生成入口正常只发一次关闭推理的请求。候选扫描仅确定原文范围，角色身份、场景和实际语言表达由模型判断。

- 必需 R/A：章节角色表与完整 D 归因，N/U/M/F 和直接心声使用稳定声源标识。
- 可选 P/T/V/L：有依据的性别声龄画像、未编号直接心声/发话原文范围、已知角色准确别名证据。仅校验精确原文定位、不重叠、结构及身份冲突，不补编语义规则。
- 引擎声明 scene_context 时增加必需 S，performance_instruction 时追加实际发声演员指导；style_tags、emotion、emotion_intensity 按声明启用 E。基础引擎不填无关表演字段。
- 必需结构无效最多一次整章修复；无效可选项单独忽略，不静默丢失正文。有效旧缓存仍可定位复用；必需候选或演绎缺失时按新协议重新生成。

分阶段声龄仍通过 `modes/voice-timeline.md` 独立并行与缓存，选音仍是独立流程。旧版模型分镜协议与串行生成不再进入 APP；历史对照脚本所需冻结协议已移到 scripts/fixtures/tts_storyboard_legacy，不随 APK 打包。