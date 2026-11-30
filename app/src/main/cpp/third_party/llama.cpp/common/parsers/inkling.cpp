#include "parsers.h"

bool is_inkling_template(const std::string & src) {
    return src.find("<|message_user|>") != std::string::npos &&
           src.find("<|content_image|>") != std::string::npos;
}

// the template makes one message block per content part, but a media marker comes inside the text of a message
// <header><|content_text|>{media}text<|end_message|> --> <header>{media}<|end_message|><header><|content_text|>text<|end_message|>
static void inkling_split_media(std::string & prompt) {
    const std::string TEXT      = "<|content_text|>";
    const std::string END       = "<|end_message|>";
    const std::string MEDIA_BEG = "<__media_";
    const std::string MEDIA_END = "__>";

    std::string out;
    size_t pos = 0;
    while (pos < prompt.size()) {
        const size_t text_pos = prompt.find(TEXT, pos);
        if (text_pos == std::string::npos) {
            break;
        }
        const size_t body_pos = text_pos + TEXT.size();
        const size_t end_pos  = prompt.find(END, body_pos);
        if (end_pos == std::string::npos) {
            break;
        }
        const size_t header_pos = prompt.rfind("<|message_", text_pos);
        const size_t media_pos  = prompt.find(MEDIA_BEG, body_pos);
        if (header_pos == std::string::npos || header_pos < pos || media_pos == std::string::npos || media_pos >= end_pos) {
            // a text block without media is kept as it is
            out.append(prompt, pos, end_pos + END.size() - pos);
            pos = end_pos + END.size();
            continue;
        }
        const std::string header = prompt.substr(header_pos, text_pos - header_pos);

        out.append(prompt, pos, text_pos - pos); // up to the text token, which is only written for a text segment
        std::string rest = prompt.substr(body_pos, end_pos - body_pos);
        for (bool first = true; !rest.empty(); first = false) {
            const size_t beg      = rest.find(MEDIA_BEG);
            const size_t end      = beg == std::string::npos ? beg : rest.find(MEDIA_END, beg);
            const bool   is_media = beg == 0 && end != std::string::npos;
            const size_t len      = is_media ? end + MEDIA_END.size() : (end == std::string::npos ? rest.size() : beg);
            if (!first) {
                out += END + header + (is_media ? "" : TEXT);
            } else if (!is_media) {
                out += TEXT;
            }
            out.append(rest, 0, len);
            rest.erase(0, len);
        }
        out.append(prompt, end_pos, END.size());
        pos = end_pos + END.size();
    }
    out.append(prompt, pos, std::string::npos);
    prompt = std::move(out);
}

// Inkling 1 and 2 - the assistant turn is a list of blocks, all closed by <|end_message|>:
//   <|message_model|><|content_thinking|>...<|end_message|>
//   <|message_model|><|content_text|>...<|end_message|>
//   <|message_model|>NAME<|content_invoke_tool_json|>{"name":"NAME","args":{...}}<|end_message|>
common_chat_params common_chat_params_init_inkling(const common_chat_template &          tmpl,
                                                   const autoparser::generation_params & inputs) {
    common_chat_params data;

    data.prompt            = common_chat_template_direct_apply_impl(tmpl, inputs);
    data.generation_prompt = common_chat_template_generation_prompt_impl(tmpl, inputs);
    data.format            = COMMON_CHAT_FORMAT_PEG_NATIVE;
    data.supports_thinking = true;

    inkling_split_media(data.prompt);

    const std::string HEADER    = "<|message_model|>";
    const std::string THINK     = "<|content_thinking|>";
    const std::string TEXT      = "<|content_text|>";
    const std::string TOOL_JSON = "<|content_invoke_tool_json|>";
    const std::string END       = "<|end_message|>";

    data.preserved_tokens = { HEADER, THINK, TEXT, TOOL_JSON, END };

    data.thinking_start_tag = THINK;
    data.thinking_end_tags  = { END };

    data.message_delimiters = {
        { COMMON_CHAT_ROLE_ASSISTANT, HEADER               },
        { COMMON_CHAT_ROLE_USER,      "<|message_user|>"   },
        { COMMON_CHAT_ROLE_SYSTEM,    "<|message_system|>" },
        { COMMON_CHAT_ROLE_TOOL,      "<|message_tool|>"   },
    };

    if (inputs.has_continuation()) {
        const auto & msg = inputs.continue_msg;

        data.generation_prompt.clear();
        if (!msg.reasoning_content.empty()) {
            data.generation_prompt = HEADER + THINK + msg.reasoning_content;
        }
        if (inputs.continue_final_message == COMMON_CHAT_CONTINUATION_CONTENT) {
            if (!data.generation_prompt.empty()) {
                data.generation_prompt += END;
            }
            data.generation_prompt += HEADER + TEXT + msg.render_content();
        }

        data.prompt.append(data.generation_prompt);
    }

    auto has_tools           = inputs.tools.is_array() && !inputs.tools.empty();
    auto has_response_format = !inputs.json_schema.is_null() && inputs.json_schema.is_object();
    auto use_tools           = has_tools && inputs.tool_choice != COMMON_CHAT_TOOL_CHOICE_NONE;
    auto extract_reasoning   = inputs.reasoning_format != COMMON_REASONING_FORMAT_NONE;

    auto parser = build_chat_peg_parser([&](common_chat_peg_builder & p) {
        auto header = p.literal(HEADER);
        auto end    = p.literal(END);

        auto think    = p.literal(THINK);
        auto thinking = p.rule("thinking", extract_reasoning ? think + p.reasoning(p.until(END)) + end :
                                                               p.atomic(p.content(think)) + p.content(p.until(END) + end));
        auto text     = p.rule("text", p.literal(TEXT) + p.content(p.until(END)) + end);

        if (has_response_format) {
            auto response_format = p.rule("response-format", p.content(p.schema(p.json(), "response-format-schema", inputs.json_schema)));
            return p.zero_or_more(header + thinking) + header + p.literal(TEXT) + response_format + end;
        }

        auto blocks = p.zero_or_more(header + (thinking | text));

        if (!use_tools) {
            return blocks;
        }

        auto tool_choice = p.choice();
        size_t tool_index = 0;
        foreach_function(inputs.tools, [&](const json & tool) {
            const auto & function = tool.at("function");
            std::string  name     = function.at("name");

            auto open = p.tool_name(p.literal(name)) + p.literal(TOOL_JSON) + p.literal("{\"name\":" + json(name).dump() + ",\"args\":");
            auto args = p.tool_args(p.json());

            tool_choice |= p.rule("tool-" + std::to_string(tool_index++), p.tool(p.tool_open(open) + args + p.tool_close(p.literal("}")) + end));
        });

        // tool calls are the last blocks of the turn
        auto calls      = inputs.parallel_tool_calls ? tool_choice + p.zero_or_more(header + tool_choice) : tool_choice;
        auto tool_calls = header + p.trigger_rule("tool-calls", calls);

        if (inputs.tool_choice == COMMON_CHAT_TOOL_CHOICE_REQUIRED) {
            return blocks + tool_calls;
        }

        return blocks + p.optional(tool_calls);
    });

    data.parser = parser.save();

    if (has_response_format || use_tools) {
        data.grammar_lazy = !has_response_format && inputs.tool_choice != COMMON_CHAT_TOOL_CHOICE_REQUIRED;
        data.grammar      = build_grammar([&](const common_grammar_builder & builder) {
            parser.build_grammar(builder, data.grammar_lazy);
        });

        if (data.grammar_lazy) {
            // a header followed by text and not by a content token is a tool call, the grammar starts at the name
            data.grammar_triggers = {
                { COMMON_GRAMMAR_TRIGGER_TYPE_PATTERN, "<\\|message_model\\|>([^<])" },
            };
            // Inkling 1: the first header is in the generation prompt, and a lazy grammar does not get the prompt.
            // an output that starts with no content token is a tool call. not for a continuation, it starts with text
            if (!inputs.has_continuation()) {
                data.grammar_triggers.push_back({ COMMON_GRAMMAR_TRIGGER_TYPE_PATTERN_FULL, "[^<]+" });
            }
        }
    }

    return data;
}
