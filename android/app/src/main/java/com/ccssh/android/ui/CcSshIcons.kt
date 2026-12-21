package com.ccssh.android.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

object CcSshIcons {
    val hosts = Icons.Filled.Home
    val terminal = vectorIcon(
        "Terminal",
        "M4 5C2.9 5 2 5.9 2 7V17C2 18.1 2.9 19 4 19H20C21.1 19 22 18.1 22 17V7C22 5.9 21.1 5 20 5H4Z " +
            "M4 7H20V17H4V7Z M6.5 9.5L9.5 12L6.5 14.5L7.8 15.8L12 12L7.8 8.2L6.5 9.5Z M12.5 14H17.5V15.6H12.5V14Z",
    )
    val files = vectorIcon("Folder", "M2 5Q2 3 4 3H10L13 6H20Q22 6 22 8V19Q22 21 20 21H4Q2 21 2 19Z")
    val fileDoc = vectorIcon("FileDoc", "M6 2C4.9 2 4 2.9 4 4V20C4 21.1 4.9 22 6 22H18C19.1 22 20 21.1 20 20V8L14 2H6Z M13 9V3.5L18.5 9H13Z")
    val image = vectorIcon("Image", "M21 19V5C21 3.9 20.1 3 19 3H5C3.9 3 3 3.9 3 5V19C3 20.1 3.9 21 5 21H19C20.1 21 21 20.1 21 19Z M8.5 13.5L11 16.51L14.5 12L19 18H5L8.5 13.5Z")
    val upload = vectorIcon("Upload", "M9 16H15V10H19L12 3L5 10H9V16Z M5 18H19V20H5V18Z")
    val download = vectorIcon("Download", "M19 9H15V3H9V9H5L12 16L19 9Z M5 18V20H19V18H5Z")
    val folderAdd = vectorIcon("FolderAdd", "M20 6H12L10 4H4C2.89 4 2 4.89 2 6V18C2 19.11 2.89 20 4 20H20C21.11 20 22 19.11 22 18V8C22 6.89 21.11 6 20 6Z M19 14H16V17H14V14H11V12H14V9H16V12H19V14Z")
    val arrowUp = vectorIcon("ArrowUp", "M4 12L5.41 13.41L11 7.83V20H13V7.83L18.58 13.42L20 12L12 4L4 12Z")
    val selectMode = vectorIcon("SelectMode", "M19 3H5C3.9 3 3 3.9 3 5V19C3 20.1 3.9 21 5 21H19C20.1 21 21 20.1 21 19V5C21 3.9 20.1 3 19 3Z M10 17L5 12L6.41 10.59L10 14.17L17.59 6.58L19 8L10 17Z")
    val monitor = vectorIcon("Monitor", "M3 13H6.5L9 6L13 18L15.5 11H21V13H16.9L13 22L9 10L7.1 15H3V13Z")
    val logout = vectorIcon("Logout", "M17 7L15.59 8.41L18.17 11H8V13H18.17L15.59 15.58L17 17L22 12L17 7Z M4 5H12V3H4C2.9 3 2 3.9 2 5V19C2 20.1 2.9 21 4 21H12V19H4V5Z")
    val mcp = vectorIcon(
        "MCP",
        "M12 2A2 2 0 0 1 14 4C14 4.74 13.6 5.39 13 5.73V7H18A2 2 0 0 1 20 9V17A2 2 0 0 1 18 19H6A2 2 0 0 1 4 17V9A2 2 0 0 1 6 7H11V5.73C10.4 5.39 10 4.74 10 4A2 2 0 0 1 12 2Z " +
            "M6 9V17H18V9H6Z M9 11.5A1.5 1.5 0 1 1 9 14.5A1.5 1.5 0 1 1 9 11.5Z M15 11.5A1.5 1.5 0 1 1 15 14.5A1.5 1.5 0 1 1 15 11.5Z",
    )
    val settings = Icons.Filled.Settings
    val add = Icons.Filled.Add
    val lock = Icons.Filled.Lock
    val refresh = Icons.Filled.Refresh
    val edit = Icons.Filled.Edit
    val delete = Icons.Filled.Delete
    val play = Icons.Filled.PlayArrow
    val check = Icons.Filled.Check
    val info = Icons.Filled.Info
    val star = Icons.Filled.Star
    val more = Icons.Filled.MoreVert
    val close = Icons.Filled.Close
    val person = Icons.Filled.Person

    private fun vectorIcon(name: String, pathData: String): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = PathParser().parsePathString(pathData).toNodes(),
            fill = SolidColor(Color.Black),
        ).build()
}
