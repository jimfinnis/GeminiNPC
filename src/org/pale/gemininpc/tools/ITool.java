package org.pale.gemininpc.tools;

/// A tool group: an object whose `@Tool` methods the model can call (see `NPCTools`). It also gives
/// instructions for using the group as a whole, which go into the persona's template as
/// `tool_instructions`, so a persona needn't explain its tools itself.
public interface ITool {
    /// When and how the NPC should use this group's tools, e.g. "look in the chests before answering;
    /// never guess". Leading and trailing blank lines are stripped.
    String getInstructions();
}
