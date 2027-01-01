-- Pandoc Lua filter for Suiren book package
-- 1. Converts fenced code blocks with `listing="..."` into numbered .listing wrappers.
-- 2. Maps selected Div blocks (`prompt-contract`, `clinic`, `invariant`, `brief`, `hints`, `gate`) to styled callouts.
-- 3. Resolves links between manuscript files to headings in the combined book.

local listing_counter = 0

function CodeBlock(el)
  if FORMAT == "html5" then
    for index, class in ipairs(el.classes) do
      if class == "proto" then
        el.classes[index] = "protobuf"
      end
    end
    if not el.classes:includes("numberLines") then
      el.classes:insert("numberLines")
    end
  end

  local caption = el.attributes["listing"]
  if caption and caption ~= "" then
    listing_counter = listing_counter + 1
    local id = el.identifier ~= "" and el.identifier or ("lst-" .. listing_counter)
    local cap_html = pandoc.RawBlock(
      "html",
      string.format('<div class="listing" id="%s"><div class="listing-caption" data-listing="%d">%s</div>', id, listing_counter, caption)
    )
    local end_html = pandoc.RawBlock("html", "</div>")
    el.attributes["listing"] = nil
    return { cap_html, el, end_html }
  end
  return el
end

function Div(el)
  local classes = el.classes
  if #classes > 0 then
    local primary = classes[1]
    if primary == "prompt-contract" or primary == "clinic" or primary == "invariant"
       or primary == "brief" or primary == "hints" or primary == "gate" then
      el.classes:insert("callout")
      el.classes:insert("callout-" .. primary)
      return el
    end
  end
  return el
end

local section_callouts = {
  ["Learning Objectives"] = "objectives",
  ["Recap"] = "recap",
  ["Check Your Intuition"] = "intuition",
  ["Verification Gate"] = "verification-gate"
}

local transform_section_blocks
local transform_nested_block

transform_nested_block = function(block)
  if block.t == "Div" or block.t == "BlockQuote" then
    block.content = transform_section_blocks(block.content)
  elseif block.t == "BulletList" or block.t == "OrderedList" then
    for index, item in ipairs(block.content) do
      block.content[index] = transform_section_blocks(item)
    end
  end
  return block
end

transform_section_blocks = function(blocks)
  local transformed = pandoc.Blocks({})
  local index = 1
  while index <= #blocks do
    local block = blocks[index]
    local section_class = nil
    if block.t == "Header" then
      local heading = pandoc.utils.stringify(block.content):gsub("^%s*(.-)%s*$", "%1")
      section_class = section_callouts[heading]
    end

    if section_class then
      local section = pandoc.Blocks({ block })
      local heading_level = block.level
      index = index + 1
      while index <= #blocks do
        local following = blocks[index]
        if following.t == "Header" and following.level <= heading_level then
          break
        end
        section:insert(transform_nested_block(following))
        index = index + 1
      end
      transformed:insert(pandoc.Div(
        section,
        pandoc.Attr("", { "section-callout", "section-callout-" .. section_class })
      ))
    else
      transformed:insert(transform_nested_block(block))
      index = index + 1
    end
  end
  return transformed
end

local function manuscript_filename(heading)
  local number = heading:match("^Chapter (%d+):")
  if number then
    number = tonumber(number)
    return string.format("%03d-chapter-%02d.md", (number + 6 + math.min(math.floor((number - 1) / 3), 3)) * 10, number)
  end

  local appendix = heading:match("^Appendix ([ABCD]):")
  if appendix then
    local names = {
      A = "250-appendix-a-authoring-transparency.md",
      B = "260-appendix-b-answer-key.md",
      C = "270-appendix-c-principles-and-practices.md",
      D = "280-appendix-d-annotated-bibliography.md"
    }
    return names[appendix]
  end

  local foundations = heading:match("^Part (I+) Foundations:")
  local parts = {
    I = "060-part-i-foundations.md",
    II = "100-part-ii-foundations.md",
    III = "140-part-iii-foundations.md",
    IV = "180-part-iv-foundations.md"
  }
  if heading:match("^Part IV Foundations:") then
    foundations = "IV"
  end
  if foundations then
    return parts[foundations]
  end

  if heading:match("^Introduction:") then
    return "040-intro-agents-and-objects.md"
  elseif heading == "Preface" then
    return "020-preface.md"
  elseif heading == "How to Use This Book" then
    return "050-how-to-use-this-book.md"
  elseif heading == "Technical Requirements & Environment Setup" then
    return "030-technical-requirements.md"
  end
  return nil
end

local function resolve_manuscript_links(document)
  local sections = {}
  local current = nil
  document:walk({
    Header = function(header)
      if header.level == 1 then
        current = manuscript_filename(pandoc.utils.stringify(header.content))
        if current then
          sections[current] = { start = header.identifier, anchors = {} }
        end
      end
      if current and header.identifier ~= "" then
        sections[current].anchors[header.identifier] = true
      end
    end
  })

  return document:walk({
    Link = function(link)
      local name, fragment = link.target:match("^([%w_.-]+%.md)#([^#]+)$")
      if not name then
        name = link.target:match("^([%w_.-]+%.md)$")
      end
      local section = sections[name]
      if section and (not fragment or section.anchors[fragment]) then
        link.target = "#" .. (fragment or section.start)
        return link
      end
    end
  })
end

function Pandoc(document)
  if FORMAT == "html5" or FORMAT == "docx" then
    document = resolve_manuscript_links(document)
  end
  if FORMAT ~= "html5" then
    return document
  end

  document.blocks = transform_section_blocks(document.blocks)

  local partOneFoundationsIndex = nil
  for index, block in ipairs(document.blocks) do
    if block.t == "Header" and block.level == 1
       and pandoc.utils.stringify(block.content):match("^Part I Foundations:") then
      partOneFoundationsIndex = index
      break
    end
  end

  if partOneFoundationsIndex == nil then
    return document
  end

  local frontMatter = pandoc.Blocks({})
  local mainMatter = pandoc.Blocks({})
  for index, block in ipairs(document.blocks) do
    if index < partOneFoundationsIndex then
      frontMatter:insert(block)
    else
      mainMatter:insert(block)
    end
  end

  local sections = pandoc.Blocks({})
  sections:insert(pandoc.Div(frontMatter, pandoc.Attr("", { "front-matter" })))
  sections:insert(pandoc.Div(mainMatter, pandoc.Attr("", { "main-matter" })))
  document.blocks = sections
  return document
end
