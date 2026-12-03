export const title = "充放电采样、写入和恢复";
export const state = (v) => {
    const rows = Object.keys(v.committed).length;
    const indexed = Object.keys(v.indexed).length;
    return {
        采集: v.running ? (Object.keys(v.pending).length === 0 ? "等待样本" : "样本等待写入") : "采集已停止",
        记录: rows === 0 ? "暂无入库" : rows === indexed ? "可读取已提交记录" : "样本已入库，等待刷新",
    };
};
export const step = (action) => ({
    Observe: "收到样本",
    CommitSample: "写入提交",
    WriteFails: "写入失败",
    ProcessStops: "进程停止",
    ServiceReconnects: "采集恢复",
    ReadHistory: "刷新历史",
}[action] ?? action);

