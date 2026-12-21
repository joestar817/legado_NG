---
id: tts_storyboard
name: 听书分镜
description: 为多人朗读拆分旁白、对白和心声，并按 TTS 引擎能力补充场景与表演信息
version: 8
---

# 听书分镜

这是 Legado NG 的听书分镜 Skill Package。

开启分阶段配音时，APP 并行使用 modes/voice-timeline.md 判断主线声龄与临时演出的原文范围。时间表和基础分镜独立缓存。只在实际发言缺声时批量选音，用户手选全书固定。

当前多人 TTS 引擎只需要基础多角色归属时，APP 使用 `modes/compact-basic.md`。原文按片段编号，模型一次返回每段的声源，可为有原文依据的新具名角色附性别和年龄段，供自动选音使用。APP 在本地校验回包和原文线索。基础分镜关闭模型推理。

仅需风格标签或情绪的引擎沿用这套对白归属，在同一次关闭推理的请求中追加 `modes/compact-expressions.md`，以片段号附加风格和情绪。

声明 `scene_context` 且需要的演绎字段均可用短协议表达时，APP 使用 `modes/compact-scenes.md`。同一次关推理的请求用段号返回场景起点和共用背景。每句的语气由 APP 从相邻原文取出。场景变化本身不会触发换声。

需要自然语言演绎指导、情绪强度等其他能力时，APP 自动装配所需模块。

1. `modules/base-routing.md`：演绎分镜的基础归因。
2. `modules/scene-context.md`：引擎声明 `scene_context` 时加载。
3. `modules/performance-instruction.md`：引擎声明 `performance_instruction` 时加载，并同时加载场景上下文层。
4. `modules/style-tags.md`：引擎声明 `style_tags` 时加载，输出供应商无关的风格概念。
5. `modules/emotion.md`：引擎声明 `emotion` 时加载；只有同时声明 `emotion_intensity` 才输出强度。

演绎分镜的公共输入与输出边界由 `modules/protocol.md` 定义。需要原文场景时由 `modes/performance-scenes.md` 生成自然场景。

能力采用向下兼容：演员层可以同时获得场景和表演指令；只支持导演层的引擎只获得场景；两者都不支持时仍可使用基础归因。用户不选择内部能力等级，TTS 脚本负责把通用信息转换成自己的接口参数。

APP 按全局多人 TTS 引擎的能力声明动态装配上述模块。能力使用“能力名@版本”参与缓存身份；Skill 只输出供应商无关语义，具体 voice/style/参数由引擎适配器映射。
