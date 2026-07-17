from pathlib import Path

from docx import Document
from docx.enum.section import WD_SECTION
from docx.enum.table import WD_CELL_VERTICAL_ALIGNMENT, WD_TABLE_ALIGNMENT
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Inches, Pt, RGBColor


ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / "output" / "小蓝书项目答辩汇报稿.docx"

BLUE = "2E74B5"
DARK_BLUE = "183A5A"
MUTED = "5F6B76"
LIGHT_BLUE = "E8EEF5"
LIGHTER_BLUE = "F4F7FA"
BORDER = "C8D2DC"
BLACK = "000000"


SPEAKERS = [
    {
        "name": "陈剑明（队长）",
        "slides": "第1-6页",
        "topic": "项目定位、功能闭环与总体技术架构",
        "paragraphs": [
            "各位老师好，我们是第30组，今天汇报的项目是“小蓝书”。我是队长陈剑明，先由我介绍项目定位、核心功能和总体架构。小蓝书不是单纯的内容社区，它要解决现实关系、线上互动和内容兴趣彼此割裂的问题。我们把用户的线下关系、关注好友等线上关系，以及帖子主题和长期兴趣建模为相互关联的多层网络，再利用跨层信息完成内容与用户推荐。",
            "第3到第5页展示了业务闭环：用户登录后可以浏览个性化内容，发布帖子并进行点赞、收藏和评论，也可以搜索用户、建立好友关系、创建会话并实时聊天。这些互动会沉淀为兴趣维护和推荐排序的数据。",
            "技术上，前端采用Vue 3与Vite，配合Vue Router、Pinia和Axios；后端使用Spring Boot、Spring Cloud微服务架构，由Gateway统一路由并校验JWT，Nacos负责服务发现，用户、帖子、推荐和聊天服务通过OpenFeign协作。数据层使用MySQL、MyBatis-Plus和Flyway，Redis负责缓存与在线状态，RabbitMQ承担异步事件，WebSocket完成实时推送；Node.js编写的Layer-Sync同步外部网络数据，整体通过Docker Compose部署。",
        ],
        "transition": "下面请赵杰介绍前端与交互设计。",
    },
    {
        "name": "赵杰",
        "slides": "第7页",
        "topic": "Vue前端与交互设计",
        "paragraphs": [
            "我负责Vue前端与交互设计。页面参考Bilibili的书架式内容组织和Medium的阅读体验，以PostCard封装帖子、主题、作者、推荐理由和互动数据，并使用瀑布流提高浏览效率。",
            "工程上通过Vue Router管理页面、Pinia维护登录和业务状态、Axios拦截器统一附加令牌；Element Plus和Naive UI提供表单、弹窗及提示组件。聊天页面采用左右分栏和气泡式布局，同时处理加载、空数据和权限失效等状态。",
        ],
        "transition": "接下来请胡竞文介绍用户模块。",
    },
    {
        "name": "胡竞文",
        "slides": "第8页",
        "topic": "用户与个性化管理",
        "paragraphs": [
            "我负责用户与个性化管理。用户服务提供注册、登录、资料查询、关注和头像管理，通过JWT识别身份，并由Gateway统一认证。",
            "数据层围绕用户、点赞和收藏建立关联，使用MyBatis-Plus访问MySQL，并用Redis缓存高频信息。个人主页展示资料、兴趣领域和历史互动，管理端用于观察用户规模及趋势。点赞、收藏和关注还会持续更新兴趣画像，使个性化结果能够长期维护。",
        ],
        "transition": "下面请时政峰介绍社交与通讯模块。",
    },
    {
        "name": "时政峰",
        "slides": "第9页",
        "topic": "社交关系与实时通讯",
        "paragraphs": [
            "我负责社交关系与实时通讯。系统设计了好友关系、好友申请事件、屏蔽关系、会话成员和消息等数据结构，支持查找用户、处理好友申请、删除好友和创建私聊。",
            "实时通信通过WebSocket与STOMP进行订阅和推送，RabbitMQ负责跨实例传递事件，Redis维护在线状态和访问限制。消息先写入MySQL及Outbox，再异步投递，从而降低数据库成功但消息未发送的不一致风险，并支持断线后的消息补拉。",
        ],
        "transition": "下面请缪延瑞介绍内容服务和推荐系统。",
    },
    {
        "name": "缪延瑞",
        "slides": "第10页",
        "topic": "内容发布服务与智能推荐",
        "paragraphs": [
            "我负责内容发布服务与智能推荐。帖子服务完成发布、查询、评论、点赞和收藏，并把互动事件发送给推荐服务，刷新用户画像与候选快照。",
            "推荐采用多层超图思路，综合结构相似度、内容语义、跨层关系、近期行为、关注关系、兴趣领域和内容新鲜度排序；离线生成基础邻居和模型权重，在线结合实时行为重排，并按互动量保留探索比例，缓解冷启动。",
            "当前数据包含294名用户和1163篇帖子，模型用户覆盖率为100%，Top20帖子覆盖率约74.9%，个性化差异指标约0.971。",
        ],
        "transition": "下面请谷炳桥介绍信息交互与架构实现。",
    },
    {
        "name": "谷炳桥",
        "slides": "第11-12页",
        "topic": "信息交互、整体架构与总结",
        "paragraphs": [
            "我负责整体架构分析与创建。第11页左侧是实时消息链路：客户端请求经过Gateway进入聊天服务，消息持久化后通过RabbitMQ传播，再由WebSocket推送给接收方；断线后可通过接口补拉。",
            "右侧体现系统分层：网关提供统一入口，Nacos与OpenFeign完成服务发现和调用，MySQL、Redis和消息队列分别负责持久化、缓存与异步解耦，Layer-Sync同步外部多层网络。Docker Compose统一管理基础设施和服务启动，保证开发与演示环境一致。",
            "以上是小蓝书项目的汇报，敬请各位老师批评指正，谢谢大家。",
        ],
        "transition": None,
    },
]


def set_east_asia_font(run, east_asia="微软雅黑", latin="Calibri"):
    run.font.name = latin
    rpr = run._element.get_or_add_rPr()
    rfonts = rpr.rFonts
    if rfonts is None:
        rfonts = OxmlElement("w:rFonts")
        rpr.insert(0, rfonts)
    rfonts.set(qn("w:ascii"), latin)
    rfonts.set(qn("w:hAnsi"), latin)
    rfonts.set(qn("w:eastAsia"), east_asia)


def set_style_font(style, size, color=BLACK, bold=False):
    style.font.name = "Calibri"
    style.font.size = Pt(size)
    style.font.color.rgb = RGBColor.from_string(color)
    style.font.bold = bold
    rpr = style.element.get_or_add_rPr()
    rfonts = rpr.rFonts
    if rfonts is None:
        rfonts = OxmlElement("w:rFonts")
        rpr.insert(0, rfonts)
    rfonts.set(qn("w:ascii"), "Calibri")
    rfonts.set(qn("w:hAnsi"), "Calibri")
    rfonts.set(qn("w:eastAsia"), "微软雅黑")


def set_cell_shading(cell, fill):
    tcpr = cell._tc.get_or_add_tcPr()
    shd = tcpr.find(qn("w:shd"))
    if shd is None:
        shd = OxmlElement("w:shd")
        tcpr.append(shd)
    shd.set(qn("w:fill"), fill)


def set_cell_margins(cell, top=80, start=120, bottom=80, end=120):
    tcpr = cell._tc.get_or_add_tcPr()
    tcmar = tcpr.first_child_found_in("w:tcMar")
    if tcmar is None:
        tcmar = OxmlElement("w:tcMar")
        tcpr.append(tcmar)
    for tag, value in (("top", top), ("start", start), ("bottom", bottom), ("end", end)):
        node = tcmar.find(qn(f"w:{tag}"))
        if node is None:
            node = OxmlElement(f"w:{tag}")
            tcmar.append(node)
        node.set(qn("w:w"), str(value))
        node.set(qn("w:type"), "dxa")


def set_table_geometry(table, widths):
    total = sum(widths)
    table.autofit = False
    table.alignment = WD_TABLE_ALIGNMENT.LEFT
    tblpr = table._tbl.tblPr

    tblw = tblpr.find(qn("w:tblW"))
    if tblw is None:
        tblw = OxmlElement("w:tblW")
        tblpr.append(tblw)
    tblw.set(qn("w:w"), str(total))
    tblw.set(qn("w:type"), "dxa")

    tblind = tblpr.find(qn("w:tblInd"))
    if tblind is None:
        tblind = OxmlElement("w:tblInd")
        tblpr.append(tblind)
    tblind.set(qn("w:w"), "120")
    tblind.set(qn("w:type"), "dxa")

    layout = tblpr.find(qn("w:tblLayout"))
    if layout is None:
        layout = OxmlElement("w:tblLayout")
        tblpr.append(layout)
    layout.set(qn("w:type"), "fixed")

    borders = tblpr.find(qn("w:tblBorders"))
    if borders is None:
        borders = OxmlElement("w:tblBorders")
        tblpr.append(borders)
    for edge in ("top", "left", "bottom", "right", "insideH", "insideV"):
        element = borders.find(qn(f"w:{edge}"))
        if element is None:
            element = OxmlElement(f"w:{edge}")
            borders.append(element)
        element.set(qn("w:val"), "single")
        element.set(qn("w:sz"), "4")
        element.set(qn("w:space"), "0")
        element.set(qn("w:color"), BORDER)

    grid = table._tbl.tblGrid
    for child in list(grid):
        grid.remove(child)
    for width in widths:
        col = OxmlElement("w:gridCol")
        col.set(qn("w:w"), str(width))
        grid.append(col)

    for row in table.rows:
        row._tr.get_or_add_trPr().append(OxmlElement("w:cantSplit"))
        for idx, cell in enumerate(row.cells):
            tcpr = cell._tc.get_or_add_tcPr()
            tcw = tcpr.find(qn("w:tcW"))
            if tcw is None:
                tcw = OxmlElement("w:tcW")
                tcpr.append(tcw)
            tcw.set(qn("w:w"), str(widths[idx]))
            tcw.set(qn("w:type"), "dxa")
            set_cell_margins(cell)
            cell.vertical_alignment = WD_CELL_VERTICAL_ALIGNMENT.CENTER


def add_page_field(paragraph):
    paragraph.alignment = WD_ALIGN_PARAGRAPH.RIGHT
    run = paragraph.add_run("第 ")
    set_east_asia_font(run)
    run.font.size = Pt(9)
    run.font.color.rgb = RGBColor.from_string(MUTED)

    field_run = paragraph.add_run()
    begin = OxmlElement("w:fldChar")
    begin.set(qn("w:fldCharType"), "begin")
    instr = OxmlElement("w:instrText")
    instr.set(qn("xml:space"), "preserve")
    instr.text = " PAGE "
    separate = OxmlElement("w:fldChar")
    separate.set(qn("w:fldCharType"), "separate")
    display = OxmlElement("w:t")
    display.text = "1"
    end = OxmlElement("w:fldChar")
    end.set(qn("w:fldCharType"), "end")
    field_run._r.extend([begin, instr, separate, display, end])
    set_east_asia_font(field_run)
    field_run.font.size = Pt(9)
    field_run.font.color.rgb = RGBColor.from_string(MUTED)

    run = paragraph.add_run(" 页")
    set_east_asia_font(run)
    run.font.size = Pt(9)
    run.font.color.rgb = RGBColor.from_string(MUTED)


def add_text_paragraph(doc, text, style="Normal", first_line=True):
    paragraph = doc.add_paragraph(style=style)
    paragraph.alignment = WD_ALIGN_PARAGRAPH.LEFT
    paragraph.paragraph_format.widow_control = True
    if first_line:
        paragraph.paragraph_format.first_line_indent = Inches(0.28)
    run = paragraph.add_run(text)
    set_east_asia_font(run)
    run.font.size = Pt(11)
    return paragraph


def add_transition(doc, text):
    paragraph = doc.add_paragraph(style="Transition")
    paragraph.paragraph_format.keep_together = True
    label = paragraph.add_run("交接：")
    set_east_asia_font(label)
    label.bold = True
    label.font.color.rgb = RGBColor.from_string(BLUE)
    content = paragraph.add_run(text)
    set_east_asia_font(content)
    content.font.color.rgb = RGBColor.from_string(DARK_BLUE)
    ppr = paragraph._p.get_or_add_pPr()
    shd = OxmlElement("w:shd")
    shd.set(qn("w:fill"), LIGHTER_BLUE)
    ppr.append(shd)


def add_heading(doc, name, slides, topic):
    heading = doc.add_paragraph(style="Heading 1")
    heading.paragraph_format.keep_with_next = True
    run = heading.add_run(name)
    set_east_asia_font(run)
    run.font.size = Pt(16)
    run.bold = True
    run.font.color.rgb = RGBColor.from_string(BLUE)

    meta = doc.add_paragraph(style="Speaker Meta")
    meta.paragraph_format.keep_with_next = True
    run = meta.add_run(f"对应PPT：{slides}    负责内容：{topic}")
    set_east_asia_font(run)
    run.font.size = Pt(9.5)
    run.font.color.rgb = RGBColor.from_string(MUTED)


def build_document():
    doc = Document()
    section = doc.sections[0]
    section.start_type = WD_SECTION.NEW_PAGE
    section.page_width = Inches(8.5)
    section.page_height = Inches(11)
    section.top_margin = Inches(1.0)
    section.right_margin = Inches(1.0)
    section.bottom_margin = Inches(1.0)
    section.left_margin = Inches(1.0)
    section.header_distance = Inches(0.492)
    section.footer_distance = Inches(0.492)

    normal = doc.styles["Normal"]
    set_style_font(normal, 11, BLACK)
    normal.paragraph_format.space_before = Pt(0)
    normal.paragraph_format.space_after = Pt(6)
    normal.paragraph_format.line_spacing = 1.25

    h1 = doc.styles["Heading 1"]
    set_style_font(h1, 16, BLUE, True)
    h1.paragraph_format.space_before = Pt(18)
    h1.paragraph_format.space_after = Pt(10)
    h1.paragraph_format.keep_with_next = True

    h2 = doc.styles["Heading 2"]
    set_style_font(h2, 13, BLUE, True)
    h2.paragraph_format.space_before = Pt(14)
    h2.paragraph_format.space_after = Pt(7)
    h2.paragraph_format.keep_with_next = True

    if "Speaker Meta" not in [s.name for s in doc.styles]:
        meta_style = doc.styles.add_style("Speaker Meta", 1)
    else:
        meta_style = doc.styles["Speaker Meta"]
    set_style_font(meta_style, 9.5, MUTED)
    meta_style.paragraph_format.space_before = Pt(0)
    meta_style.paragraph_format.space_after = Pt(5)
    meta_style.paragraph_format.line_spacing = 1.15

    if "Transition" not in [s.name for s in doc.styles]:
        transition_style = doc.styles.add_style("Transition", 1)
    else:
        transition_style = doc.styles["Transition"]
    set_style_font(transition_style, 10.5, DARK_BLUE)
    transition_style.paragraph_format.left_indent = Inches(0.18)
    transition_style.paragraph_format.right_indent = Inches(0.18)
    transition_style.paragraph_format.space_before = Pt(3)
    transition_style.paragraph_format.space_after = Pt(8)
    transition_style.paragraph_format.line_spacing = 1.15

    header = section.header
    hp = header.paragraphs[0]
    hp.alignment = WD_ALIGN_PARAGRAPH.LEFT
    hp.paragraph_format.space_after = Pt(0)
    hr = hp.add_run("LITTLE BLUE NOTE  |  项目实训团队答辩汇报稿")
    set_east_asia_font(hr)
    hr.font.size = Pt(8.5)
    hr.font.color.rgb = RGBColor.from_string(MUTED)

    footer = section.footer
    fp = footer.paragraphs[0]
    fp.paragraph_format.space_before = Pt(0)
    add_page_field(fp)

    kicker = doc.add_paragraph()
    kicker.paragraph_format.space_before = Pt(10)
    kicker.paragraph_format.space_after = Pt(3)
    kr = kicker.add_run("2026年项目实训 · 第30组")
    set_east_asia_font(kr)
    kr.bold = True
    kr.font.size = Pt(10.5)
    kr.font.color.rgb = RGBColor.from_string(BLUE)

    title = doc.add_paragraph()
    title.paragraph_format.space_before = Pt(0)
    title.paragraph_format.space_after = Pt(4)
    tr = title.add_run("小蓝书项目实训团队答辩汇报稿")
    set_east_asia_font(tr)
    tr.bold = True
    tr.font.size = Pt(24)
    tr.font.color.rgb = RGBColor.from_string(DARK_BLUE)

    subtitle = doc.add_paragraph()
    subtitle.paragraph_format.space_before = Pt(0)
    subtitle.paragraph_format.space_after = Pt(4)
    sr = subtitle.add_run("对应PPT第1-12页  |  正文约1700字")
    set_east_asia_font(sr)
    sr.font.size = Pt(11)
    sr.font.color.rgb = RGBColor.from_string(MUTED)

    members = doc.add_paragraph()
    members.paragraph_format.space_before = Pt(0)
    members.paragraph_format.space_after = Pt(10)
    mr = members.add_run("团队成员：陈剑明、赵杰、胡竞文、时政峰、缪延瑞、谷炳桥")
    set_east_asia_font(mr)
    mr.font.size = Pt(10)
    mr.font.color.rgb = RGBColor.from_string(MUTED)

    arrangement = doc.add_paragraph(style="Heading 1")
    arrangement.paragraph_format.space_before = Pt(8)
    arrangement.paragraph_format.space_after = Pt(7)
    ar = arrangement.add_run("汇报安排")
    set_east_asia_font(ar)
    ar.font.size = Pt(16)
    ar.bold = True
    ar.font.color.rgb = RGBColor.from_string(BLUE)

    table = doc.add_table(rows=1, cols=3)
    headers = ["汇报人", "PPT页码", "主要内容"]
    for idx, text in enumerate(headers):
        cell = table.rows[0].cells[idx]
        set_cell_shading(cell, LIGHT_BLUE)
        paragraph = cell.paragraphs[0]
        paragraph.alignment = WD_ALIGN_PARAGRAPH.CENTER
        paragraph.paragraph_format.space_before = Pt(0)
        paragraph.paragraph_format.space_after = Pt(0)
        run = paragraph.add_run(text)
        set_east_asia_font(run)
        run.bold = True
        run.font.size = Pt(9.5)
        run.font.color.rgb = RGBColor.from_string(DARK_BLUE)

    for speaker in SPEAKERS:
        cells = table.add_row().cells
        values = [speaker["name"], speaker["slides"].replace("第", "").replace("页", ""), speaker["topic"]]
        for idx, text in enumerate(values):
            paragraph = cells[idx].paragraphs[0]
            paragraph.alignment = WD_ALIGN_PARAGRAPH.CENTER if idx < 2 else WD_ALIGN_PARAGRAPH.LEFT
            paragraph.paragraph_format.space_before = Pt(0)
            paragraph.paragraph_format.space_after = Pt(0)
            paragraph.paragraph_format.line_spacing = 1.15
            run = paragraph.add_run(text)
            set_east_asia_font(run)
            run.font.size = Pt(9.5)
            run.font.color.rgb = RGBColor.from_string(BLACK)
    set_table_geometry(table, [2160, 1152, 6048])

    after_table = doc.add_paragraph()
    after_table.paragraph_format.space_before = Pt(0)
    after_table.paragraph_format.space_after = Pt(0)

    for speaker in SPEAKERS:
        add_heading(doc, speaker["name"], speaker["slides"], speaker["topic"])
        for paragraph in speaker["paragraphs"]:
            add_text_paragraph(doc, paragraph)
        if speaker["transition"]:
            add_transition(doc, speaker["transition"])

    doc.core_properties.title = "小蓝书项目实训团队答辩汇报稿"
    doc.core_properties.subject = "第30组项目实训答辩讲稿"
    doc.core_properties.author = "第30组"
    doc.core_properties.keywords = "小蓝书, 项目实训, 答辩, 汇报稿"
    doc.core_properties.comments = "正文约1700字，对应PPT第1-12页。"

    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    doc.save(OUTPUT)
    return OUTPUT


if __name__ == "__main__":
    output = build_document()
    speech_text = "".join(
        paragraph
        for speaker in SPEAKERS
        for paragraph in speaker["paragraphs"] + ([speaker["transition"]] if speaker["transition"] else [])
    )
    print(f"output={output}")
    print(f"speech_chars={len(speech_text)}")
