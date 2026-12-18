// X3 (server down): Storyteller's container stopped, a call gives server-unreachable.
export default async ({ openTest, log, docker }) => {
    docker("stop", "wcx-storyteller");
    const page = await openTest();
    const r = await page.eval(`connector.probe("http://localhost:8796/api/v2/books")`);
    await page.close();
    log("container stopped; GET http://localhost:8796/api/v2/books ->", r);
    return { pass: r.code === "server-unreachable", summary: `container stopped -> ${r.code}: ${r.message}` };
};
