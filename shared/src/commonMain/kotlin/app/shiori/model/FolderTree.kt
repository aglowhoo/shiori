package app.shiori.model

/** フォルダを重ねられる深さ。これより深いと、探すのも入れるのも手間になる */
const val MAX_FOLDER_DEPTH = 3

/** フォルダの親子関係をたどる。階層はフォルダのIDで表し、いちばん外側は null */
class FolderTree(val folders: List<Folder>) {
    private val byId = folders.associateBy { it.id }
    private val byParent = folders.groupBy { it.parentId }

    fun find(id: String?): Folder? = byId[id]
    fun childrenOf(level: String?): List<Folder> = byParent[level].orEmpty()
    fun hasChildren(id: String?): Boolean = childrenOf(id).isNotEmpty()

    /** いちばん外側のフォルダから [id] のフォルダまで */
    fun pathTo(id: String?): List<Folder> =
        generateSequence(find(id)) { find(it.parentId) }.take(MAX_FOLDER_DEPTH).toList().asReversed()

    /** [id] のフォルダを選んだときに、棚に出す階層。中にフォルダがなければ、自分のいる階層のまま */
    fun levelOf(id: String?): String? = if (hasChildren(id) && id != null) id else find(id)?.parentId

    /** この階層に新しいフォルダを作れるか */
    fun canAddTo(level: String?): Boolean = pathTo(level).size < MAX_FOLDER_DEPTH

    /** [id] のフォルダを [parent] の中へ移せるか。自分の中には移せず、深さの上限も超えられない */
    fun canMove(id: String, parent: String?): Boolean {
        val folder = find(id) ?: return false
        val path = pathTo(parent)
        return folder.parentId != parent && path.none { it.id == id } && path.size + heightOf(id) <= MAX_FOLDER_DEPTH
    }

    private fun heightOf(id: String): Int = 1 + (childrenOf(id).maxOfOrNull { heightOf(it.id) } ?: 0)
}
